//! Native core for iloadroid.
//!
//! This crate does the actual Apple-ID sign-in (GrandSlam/SRP + two-factor +
//! anisette) and device install work by depending directly on `isideload`
//! (MIT, by the author of nab138/iloader) and the `idevice` crate it uses
//! for device communication, rather than re-implementing Apple's private
//! protocols ourselves. UniFFI generates the Kotlin bindings Android calls
//! into (see `uniffi-bindgen generate` in the Gradle build).
//!
//! Login/2FA/anisette: real and should work as soon as this is built for
//! Android and the app has network access — no device required.
//!
//! Device install: `isideload`'s device layer talks the `usbmuxd` *protocol*
//! (it is a client, not a USB driver). There's deliberately no UDID or
//! socket address for the app's user to type -- `detect_single_device`/
//! `install_ipa` below always look at [DEFAULT_USBMUXD_SOCKET], a fixed
//! path a root-launched daemon is expected to bind to. Stock Android has
//! no such daemon yet, so detection will report "no device" until one
//! exists. Standing one up on-device (cross-compiling the usbmuxd/libusb C
//! project for Android and running it as a root service, since this app is
//! root-focused, then binding it to DEFAULT_USBMUXD_SOCKET) is the next
//! milestone and is NOT implemented by this crate.

use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};

use isideload::anisette::remote_v3::{DEFAULT_ANISETTE_V3_URL, RemoteV3AnisetteProvider};
use isideload::auth::apple_account::{
    AppleAccount, TwoFactorCallbackParams, TwoFactorCallbackResponse,
};
use isideload::dev::developer_session::DeveloperSession;
use isideload::sideload::builder::{SideloaderBuilder, TeamSelection};
use isideload::util::fs_storage::FsStorage;
use idevice::provider::UsbmuxdProvider;
use idevice::usbmuxd::{UsbmuxdAddr, UsbmuxdConnection};

/// Set once by `init_native`, from the app's own writable per-app directory
/// (Android's `Context.filesDir`, passed down from Kotlin -- there is no
/// other sane default on Android, where the process's cwd is typically "/"
/// and NOT writable). isideload's `FsStorage::default()` otherwise writes
/// relative to "." and fails with "Read-only file system" the first time
/// anisette state or a signing certificate needs to be persisted.
static STORAGE_DIR: OnceLock<PathBuf> = OnceLock::new();

fn storage_dir() -> PathBuf {
    STORAGE_DIR
        .get()
        .cloned()
        .unwrap_or_else(|| PathBuf::from("."))
}

uniffi::setup_scaffolding!();

/// One step of the sign-in state machine, handed back to Kotlin after
/// `start_login` or `submit_two_factor_code`.
#[derive(uniffi::Enum, Debug, Clone)]
pub enum LoginStep {
    /// Fully signed in. Call `install_ipa` next.
    LoggedIn,
    /// Apple sent (or is about to send) a verification code to the
    /// account's trusted devices. Prompt the user for it and call
    /// `submit_two_factor_code`.
    NeedsTrustedDeviceCode,
    /// Apple wants an SMS code sent to one of these numbers instead
    /// (last two digits only, as Apple gives them).
    NeedsSmsCode { candidate_numbers: Vec<String> },
    Error { message: String },
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct DeviceInfo {
    pub udid: String,
    pub connection: String,
}

// Note: this field is deliberately NOT named `message` -- uniffi-rs
// generates `IosCoreException` as a `kotlin.Exception` subclass with its
// own overridden `message` property, and a variant field also named
// `message` collides with that override (two `message` declarations in
// the same Kotlin class => "Overload resolution ambiguity" at compile
// time). `reason` sidesteps it.
#[derive(uniffi::Error, Debug, thiserror::Error)]
pub enum IosCoreError {
    #[error("{reason}")]
    Failed { reason: String },
}

impl From<String> for IosCoreError {
    fn from(reason: String) -> Self {
        IosCoreError::Failed { reason }
    }
}

fn to_err<E: std::fmt::Display>(e: E) -> IosCoreError {
    IosCoreError::Failed {
        reason: e.to_string(),
    }
}

/// Kotlin implements this to receive install progress (0.0..=1.0).
#[uniffi::export(with_foreign)]
pub trait InstallProgressCallback: Send + Sync {
    fn on_progress(&self, fraction: f32);
}

/// Call once at process start, mirroring `isideload::init()` (wires up
/// better error context formatting for network errors).
///
/// Also installs rustls's default crypto provider. Both `ring` and
/// `aws-lc-rs` end up linked in this binary (isideload's codesigning
/// dependencies pull in `ring`; idevice's TLS stack pulls in `aws-lc-rs`),
/// so rustls can't auto-select one and panics the first time anything
/// tries to build a TLS client ("No rustls crypto provider is
/// configured") until this runs. `install_default()` is safe to call more
/// than once (e.g. once per `IosCoreViewModel`) -- it just returns an
/// `Err` if a provider is already installed, which we ignore.
///
/// Note: this crate does NOT initialize rustls-platform-verifier on
/// Android (no JNI/Context handles are wired up for it, deliberately --
/// see rust/vendor/isideload-0.3.17/src/auth/grandslam.rs). Every reqwest
/// client this crate's dependencies build on Android uses an explicit
/// webpki-roots-only rustls::ClientConfig instead, so the platform
/// verifier is never touched.
///
/// `storage_dir` should be the app's own writable per-app directory
/// (Kotlin's `Context.filesDir.absolutePath`) -- anisette state and
/// signing certificates get written under it (see [storage_dir]/
/// [STORAGE_DIR]). Safe to call more than once; only the first call's
/// `storage_dir` sticks.
#[uniffi::export]
pub fn init_native(storage_dir: String) {
    let _ = STORAGE_DIR.set(PathBuf::from(storage_dir));
    let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
    let _ = isideload::init();
}

enum DriverMsg {
    Start { email: String, password: String },
    TwoFactor(TwoFactorCallbackResponse),
}

enum WorkerMsg {
    Step(LoginStep),
}

/// A single sign-in attempt plus (once logged in) the session used for
/// installs. Create one with `AppleLoginSession()` from Kotlin.
#[derive(uniffi::Object)]
pub struct AppleLoginSession {
    to_worker: std::sync::mpsc::SyncSender<DriverMsg>,
    from_worker: Mutex<std::sync::mpsc::Receiver<WorkerMsg>>,
    account: Arc<Mutex<Option<AppleAccount>>>,
    email: Mutex<Option<String>>,
}

#[uniffi::export]
impl AppleLoginSession {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        let (to_worker_tx, to_worker_rx) = std::sync::mpsc::sync_channel::<DriverMsg>(1);
        let (from_worker_tx, from_worker_rx) = std::sync::mpsc::sync_channel::<WorkerMsg>(1);

        let account_slot: Arc<Mutex<Option<AppleAccount>>> = Arc::new(Mutex::new(None));
        let account_slot_worker = account_slot.clone();

        std::thread::Builder::new()
            .name("ios-core-login".into())
            .spawn(move || {
                let rt = match tokio::runtime::Builder::new_multi_thread()
                    .enable_all()
                    .build()
                {
                    Ok(rt) => rt,
                    Err(e) => {
                        let _ = from_worker_tx.send(WorkerMsg::Step(LoginStep::Error {
                            message: format!("Failed to start async runtime: {e}"),
                        }));
                        return;
                    }
                };

                // Arc so each invocation of the (Fn, re-callable) 2FA
                // callback below can clone its own handle into the async
                // block it returns, rather than moving the receiver itself.
                // Also lets a login attempt be retried: the receiver
                // survives past a single Start/TwoFactor round-trip.
                let to_worker_rx = Arc::new(Mutex::new(to_worker_rx));

                // The thread stays alive across repeated sign-in attempts
                // (e.g. the user retries after a wrong password or a
                // transient network error) instead of exiting after the
                // first one -- a one-shot thread meant every call after the
                // first attempt, success or failure, got "Login worker is
                // no longer running" instead of a real retry.
                loop {
                    let (email, password) = match to_worker_rx.lock().unwrap().recv() {
                        Ok(DriverMsg::Start { email, password }) => (email, password),
                        _ => return,
                    };

                    let from_worker_tx2 = from_worker_tx.clone();
                    let to_worker_rx2 = to_worker_rx.clone();

                    // A panic anywhere in here (network/TLS/crypto code we
                    // don't control) would otherwise silently kill this
                    // thread and drop from_worker_tx, which Kotlin only
                    // ever saw as a generic "disconnected unexpectedly".
                    // Catch it and report the real message instead.
                    let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                        rt.block_on(async {
                            // Explicit FsStorage rooted at the app's writable
                            // data dir -- see [storage_dir]. Without this,
                            // isideload falls back to FsStorage::default()
                            // ("."), which is not writable on Android and
                            // fails anisette provisioning with "Read-only
                            // file system".
                            let anisette_provider = RemoteV3AnisetteProvider::new(
                                DEFAULT_ANISETTE_V3_URL,
                                Box::new(FsStorage::new(storage_dir().join("anisette"))),
                                "0".to_string(),
                            )?;
                            AppleAccount::builder(&email)
                                .anisette_provider(anisette_provider)
                                .login(&password, |params: TwoFactorCallbackParams| {
                                    let from_worker_tx = from_worker_tx2.clone();
                                    let to_worker_rx = to_worker_rx2.clone();
                                    async move {
                                        let step = if params.sms {
                                            LoginStep::NeedsSmsCode {
                                                candidate_numbers: params
                                                    .numbers
                                                    .iter()
                                                    .map(|n| n.number_with_dial_code.clone())
                                                    .collect(),
                                            }
                                        } else {
                                            LoginStep::NeedsTrustedDeviceCode
                                        };
                                        let _ = from_worker_tx.send(WorkerMsg::Step(step));

                                        // Block this (tokio multi-thread)
                                        // worker until Kotlin submits a code
                                        // via `submit_two_factor_code`.
                                        let response = tokio::task::block_in_place(|| {
                                            to_worker_rx.lock().unwrap().recv()
                                        });
                                        match response {
                                            Ok(DriverMsg::TwoFactor(r)) => Ok(r),
                                            _ => Ok(TwoFactorCallbackResponse::Abort),
                                        }
                                    }
                                })
                                .await
                        })
                    }));

                    match outcome {
                        Ok(Ok(account)) => {
                            *account_slot_worker.lock().unwrap() = Some(account);
                            let _ = from_worker_tx.send(WorkerMsg::Step(LoginStep::LoggedIn));
                        }
                        Ok(Err(report)) => {
                            let _ = from_worker_tx.send(WorkerMsg::Step(LoginStep::Error {
                                message: format!("{report:?}"),
                            }));
                        }
                        Err(panic_payload) => {
                            let message = panic_payload
                                .downcast_ref::<&str>()
                                .map(|s| s.to_string())
                                .or_else(|| panic_payload.downcast_ref::<String>().cloned())
                                .unwrap_or_else(|| "Login crashed with no message".into());
                            let _ = from_worker_tx.send(WorkerMsg::Step(LoginStep::Error {
                                message: format!("Login crashed: {message}"),
                            }));
                        }
                    }
                }
            })
            .expect("failed to spawn login worker thread");

        Arc::new(Self {
            to_worker: to_worker_tx,
            from_worker: Mutex::new(from_worker_rx),
            account: account_slot,
            email: Mutex::new(None),
        })
    }

    /// Begin signing in. Blocks (run this off the main thread from Kotlin,
    /// e.g. `Dispatchers.IO`) until Apple either logs the account straight
    /// in, asks for a 2FA code, or the attempt fails.
    pub fn start_login(&self, email: String, password: String) -> LoginStep {
        *self.email.lock().unwrap() = Some(email.clone());
        if self
            .to_worker
            .send(DriverMsg::Start { email, password })
            .is_err()
        {
            return LoginStep::Error {
                message: "Login worker is no longer running".into(),
            };
        }
        self.recv_step()
    }

    /// Submit the code the user typed in (the one Apple "asked the device"
    /// for). Blocks until the next step is known.
    pub fn submit_two_factor_code(&self, code: String) -> LoginStep {
        if self
            .to_worker
            .send(DriverMsg::TwoFactor(TwoFactorCallbackResponse::SubmitCode(
                code,
            )))
            .is_err()
        {
            return LoginStep::Error {
                message: "Login worker is no longer running".into(),
            };
        }
        self.recv_step()
    }

    fn recv_step(&self) -> LoginStep {
        match self.from_worker.lock().unwrap().recv() {
            Ok(WorkerMsg::Step(step)) => step,
            Err(_) => LoginStep::Error {
                message: "Login worker disconnected unexpectedly".into(),
            },
        }
    }

    /// Install an .ipa to the one device currently paired over the
    /// on-device usbmuxd socket (see [DEFAULT_USBMUXD_SOCKET]). There is no
    /// UDID or socket to type in: callers should already have confirmed
    /// exactly one device is present via [detect_single_device] first.
    pub fn install_ipa(
        &self,
        device_udid: String,
        ipa_path: String,
        progress: Arc<dyn InstallProgressCallback>,
    ) -> Result<(), IosCoreError> {
        let account = self.account.clone();
        let rt = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(to_err)?;

        rt.block_on(async move {
            let mut guard = account.lock().unwrap();
            let account = guard.as_mut().ok_or_else(|| IosCoreError::Failed {
                reason: "Not signed in yet".into(),
            })?;

            let dev_session = DeveloperSession::from_account(account)
                .await
                .map_err(|e| to_err(format!("{e:?}")))?;

            let mut sideloader = SideloaderBuilder::new(dev_session, account.email.clone())
                .team_selection(TeamSelection::First)
                // Same reasoning as the anisette provider above: explicit
                // writable storage for signing certs instead of isideload's
                // default (which is unwritable on Android).
                .storage(Box::new(FsStorage::new(storage_dir().join("certs"))))
                .build();

            let addr = parse_usbmuxd_addr(DEFAULT_USBMUXD_SOCKET)?;
            let mut conn = addr.connect(0).await.map_err(to_err)?;
            let label = "com.classityreal.iloadroid".to_string();
            let provider = resolve_provider(&mut conn, addr, &device_udid, &label)
                .await
                .map_err(to_err)?;

            sideloader
                .install_app(
                    &provider,
                    std::path::PathBuf::from(ipa_path),
                    false,
                    Some(move |fraction: f32| {
                        let progress = progress.clone();
                        async move { progress.on_progress(fraction) }
                    }),
                )
                .await
                .map_err(|e| to_err(format!("{e:?}")))?;

            Ok(())
        })
    }
}

/// Where a root-launched usbmuxd-compatible daemon is expected to listen.
/// NOT started by this crate yet -- see the module docs. Once a root
/// service binds this socket, [detect_single_device] and [install_ipa]
/// start working with no other change needed.
pub const DEFAULT_USBMUXD_SOCKET: &str = "/data/local/tmp/iloadroid-usbmuxd.sock";

fn parse_usbmuxd_addr(spec: &str) -> Result<UsbmuxdAddr, IosCoreError> {
    if let Ok(addr) = spec.parse() {
        return Ok(UsbmuxdAddr::TcpSocket(addr));
    }
    #[cfg(unix)]
    {
        Ok(UsbmuxdAddr::UnixSocket(spec.to_string()))
    }
    #[cfg(not(unix))]
    {
        Err(IosCoreError::Failed {
            reason: format!("Not a valid host:port address: {spec}"),
        })
    }
}

async fn resolve_provider(
    conn: &mut UsbmuxdConnection,
    addr: UsbmuxdAddr,
    udid: &str,
    label: &str,
) -> Result<UsbmuxdProvider, idevice::IdeviceError> {
    let device = conn.get_device(udid).await?;
    Ok(device.to_provider(addr, label))
}

/// Looks for exactly one device on [DEFAULT_USBMUXD_SOCKET] -- the normal
/// case for a sideloading tool used with one phone plugged in at a time.
/// There is nothing for the user to type: `Ok(None)` means either no cable
/// is plugged in or (today, always) no usbmuxd-compatible daemon is
/// listening yet; `Ok(Some(_))` means it found exactly one device;
/// `Err` only for the rare case of more than one device, which the caller
/// should surface rather than guess between.
#[uniffi::export]
pub fn detect_single_device() -> Result<Option<DeviceInfo>, IosCoreError> {
    match list_paired_devices_at(DEFAULT_USBMUXD_SOCKET) {
        Ok(devices) => match devices.len() {
            0 => Ok(None),
            1 => Ok(Some(devices.into_iter().next().unwrap())),
            _ => Err(IosCoreError::Failed {
                reason: format!(
                    "{} devices detected at once -- unplug all but one",
                    devices.len()
                ),
            }),
        },
        // No daemon listening yet (ECONNREFUSED/ENOENT) reads the same as
        // "no device" to the user -- there's no cable/UDID for them to fix.
        Err(_) => Ok(None),
    }
}

fn list_paired_devices_at(usbmuxd_socket: &str) -> Result<Vec<DeviceInfo>, IosCoreError> {
    let rt = tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()
        .map_err(to_err)?;

    rt.block_on(async move {
        let addr = parse_usbmuxd_addr(usbmuxd_socket)?;
        let mut conn = addr.connect(0).await.map_err(to_err)?;
        let devices = conn.get_devices().await.map_err(to_err)?;
        Ok(devices
            .into_iter()
            .map(|d| DeviceInfo {
                udid: d.udid,
                connection: format!("{:?}", d.connection_type),
            })
            .collect())
    })
}

# Vendored copy

This is a vendored, patched copy of [`isideload` 0.3.17](https://crates.io/crates/isideload)
(MIT licensed), pulled in via `[patch.crates-io]` in `rust/ios-core/Cargo.toml`.

The only intentional change is in `src/auth/grandslam.rs` (+ the matching
`Cargo.toml` dependency addition): on Android, `build_reqwest_client` builds
an explicit, webpki-roots-only `rustls::ClientConfig` instead of relying on
reqwest's default `rustls-platform-verifier` backend, which needs a JNI
`Env`/`Context` this app doesn't wire up. See the `ANDROID PATCH` comments
in that file.

Do not hand-edit anything else here -- if upstream `isideload` cuts a new
version with a fix we need, re-vendor from crates.io and re-apply just that
patch rather than hand-merging.

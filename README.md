# NAS — Nova App Store

NAS is Nova Inc's private app store for Android: it installs and
auto-updates every Nova-built app (AGT, Nova, and future apps) straight
from GitHub — no download links, no manual installs.

- Signed registry catalogue (Ed25519), polled from the nas-registry repo
- Verify-then-install gate on every update: package, version, SHA-256,
  signer pin — fail closed, no exceptions
- Silent updates for NAS-managed apps on Android 12+
- iOS App Store-style UI: Today · Apps · Updates · Search
- Light / Dark / System themes; release + debug tracks

Spec: the build contract lives with the project (NAS-SPEC).

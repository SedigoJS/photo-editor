# Handoff (2026-12-29)

**Done:** v0.3. Stable signing in CI through the `SIGNING_KEY` secret, releases `build-N`, "Check for updates" button. Removed ONNX Runtime's network permissions and telemetry, present in v0.1 and v0.2.

**Verified:** unit tests pass with real models; CI green; APK requests no permissions.

**Not verified:** v0.3 on a phone. No release exists until the owner adds the secret.

**Next:** owner adds `SIGNING_KEY`, re-runs the latest build, then installs `panel.apk` from Releases (uninstalling a GitHub-built copy one last time).

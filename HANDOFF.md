# Handoff (2026-12-29)

**Done:** v0.2. Owner's "panel." layout in amber/charcoal; Smart drops weak detector guesses (hair, glasses, clothes); redo and zoom buttons.

**Verified:** unit tests pass with real models on a sample page. Screen rendered with Robolectric (temporary, not committed). APK builds.

**Not verified:** v0.2 has not run on a phone. Speed, memory, touch and export are untested there.

**Known limits:** Smart misses giant hollow sound effects and may skip lettering drawn on signs (use Outline or Plain). CI debug builds are signed with a new key each time, so uninstall before updating.

**Next:** the owner tries v0.2 and reports false or missed marks.

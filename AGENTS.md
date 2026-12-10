# MusicTrimmer project rules

- Make changes in small, focused steps.
- Before editing, read the target file and these project instructions. Find callers before changing existing behavior.
- After each change, run the quickest relevant local checks available, such as formatting, lint, or unit tests. Do not run a full Android APK build locally unless asked.
- Fix local check failures before sending a build to GitHub Actions.
- Use GitHub Actions for full Android compilation and APK generation. Push a build-ready commit only when asked or when the user explicitly requests the build workflow.
- If a check cannot run, report `UNVERIFIED` and explain why.
- Before reporting completion, review the final diff and summarize the files changed and checks run.

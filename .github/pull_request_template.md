## Summary

<!-- What changed, and why? Link the issue with "Closes #N". -->

## Verification

- [ ] `verify` is green. It is the only required check and covers both the `app` job (`jvmTest` + `assembleDebug`) and the `share-worker` job (`tsc` + `vitest`).
- [ ] I ran the relevant command locally if CI is not available (`./gradlew :composeApp:jvmTest`, `./gradlew :composeApp:assembleDebug`, `pnpm --dir shareWorker test`).
- [ ] I updated docs or the issue tracker where behavior changed.

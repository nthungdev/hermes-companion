## Summary

<!-- Briefly describe what this pull request changes and why. -->

## Related issue

<!-- Link any related issue, for example: Closes #123 -->

## Testing

<!-- Describe how you verified this change (devices, emulators, or tests run). -->

- [ ] `./gradlew testDebugUnitTest`
- [ ] `./gradlew lintDebug`
- [ ] `./gradlew assembleDebug assembleRelease -PallowDebugSigning=true`
- [ ] `./scripts/check-release-config.sh` (if build or signing configuration changed)

## Checklist

- [ ] No keystores, tokens, or personal hostnames are committed
- [ ] Room schema version, migration, test, and exported JSON under `mobile/schemas/` updated (if `ChatHistoryDatabase` changed)
- [ ] Documentation updated where behavior or setup changed

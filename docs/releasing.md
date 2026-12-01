# Releasing

## Snapshots

Every push to `main` publishes the `-SNAPSHOT` version from `gradle.properties` to
`https://repo.opencollab.dev/maven-snapshots`.

For a local copy, use `./gradlew publishToMavenLocal`.

## Making a release

There can be no release yet: the Cloudburst protocol library has no 3.0.0 release, and a release must not depend on a
snapshot (`checkReleaseDependencies` fails it).

1. Set `version` in `gradle.properties` to `X.Y.Z` (no `-SNAPSHOT`), and update the version in the installation
   snippets of the [README](../README.md#installation) and [api.md](api.md#installation). Commit.
2. Tag the commit `vX.Y.Z` and push both. The tag publishes the release to `https://repo.opencollab.dev/maven-releases`.
3. Publish a GitHub release from the tag.
4. Write `X.Y.Z` into `paletter/api/released.version` and `paletter-recipes/api/released.version`. From then on the
   build fails on binary incompatible API changes against that release (see [api.md](api.md)).
5. Set `version` to the next `-SNAPSHOT` and commit.

Signing is optional: with the secrets `PALETTER_SIGNING_KEY` (an ASCII-armored PGP key) and `PALETTER_SIGNING_PASSWORD`,
releases are signed; without them nothing is.

# Tag-driven mobile releases

Wingmate is released about once a month. A release is named after its date,
`vDD-MM-YYYY`, for example `v23-12-2026`. Android and iOS releases are started by
tags with that name, but each platform uses its own prefix.

## Version numbers

`ci_scripts/release_version.sh v23-12-2026` checks the date and prints what the
stores need:

| Where | Value | Why |
|---|---|---|
| Tags, release notes, Google Play, Settings > About on iOS | `v23-12-2026` | The release name |
| App Store and TestFlight | `2026.12.23` | Apple only accepts numbers separated by dots, and each version must be higher than the last, so the year comes first |
| Android version code | `1020261223` | 1,000,000,000 + YYYYMMDD, higher than every earlier code |

A date can only be used once. If a release has to be corrected on the same day,
name the new one after the next day. Once `2026.12.23` is on the App Store,
versions such as `1.13.0` are too low to be accepted again.

Wingmate Call (`call-vX.Y.Z`), Wingmate Agent and the desktop app keep their own
version numbers. Releases up to 1.12.0 used `vX.Y.Z`.

## Android (GitHub Actions)

- `v23-12-2026` starts `.github/workflows/deploy-play.yml`, which publishes that
  release to Google Play's open-testing `beta` track.
- `production-v23-12-2026` on the same commit starts
  `.github/workflows/promote-play-production.yml`, which promotes that beta
  release to the `production` track.

The Android version code is derived from the date, so each Play
artifact has a deterministic, increasing version code. Localized Play release
notes must exist before tagging; see
[`release-notes/README.md`](../release-notes/README.md) for the file layout and
release sequence.

Ordinary branch pushes do not deploy the Android app.

## iOS (Xcode Cloud via GitHub Actions)

iOS releases use channel-prefixed tags:

- `staging/v23-12-2026` starts `.github/workflows/trigger-xcode-cloud.yml`, which calls
  the App Store Connect API (`POST /v1/ciBuildRuns`) to run the staging Xcode
  Cloud workflow against that tag.
- `prod/v23-12-2026` starts `.github/workflows/trigger-xcode-cloud.yml` against the
  production Xcode Cloud workflow.
- You can also re-run any existing tag manually via **Actions → Trigger Xcode
  Cloud release build → Run workflow** (`workflow_dispatch`).

### App Store "What's New"

After it has started the build, a `prod/` tag creates the App Store version and fills in "What's New"
from `release-notes/vDD-MM-YYYY/app-store/`; see [`release-notes/README.md`](../release-notes/README.md).
It never submits anything. When the build has arrived, choose it in App Store Connect and submit it.

- The first App Store version has no "What's New". Set that version up by hand with
  [`iosApp/AppStore/README.md`](../iosApp/AppStore/README.md).
- If the notes are missing or a language lacks a text, the job fails after the build has started. Nothing
  is lost: write the text in App Store Connect.
- A version that is waiting for review is never changed.

### Required credentials and configuration

Create an App Store Connect API key (App Manager or Admin role) and store these
secrets in Infisical (fetched automatically by the workflow) or in GitHub
Actions repository secrets:

- `ASC_KEY_ID` — App Store Connect API Key ID
- `ASC_ISSUER_ID` — App Store Connect Issuer ID (UUID)
- `ASC_PRIVATE_KEY` — contents of the `.p8` key file (raw PEM, `\n`-escaped
  PEM, or base64-encoded PEM)

Workflow selection (optional GitHub repository variables or Infisical values):

- Staging defaults to looking up the workflow named `Default` on App Store
  Connect app `6743526254`. Override with `ASC_XCODE_CLOUD_STAGING_WORKFLOW_ID`
  (exact UUID) or `ASC_APP_ID` + `ASC_XCODE_CLOUD_STAGING_WORKFLOW_NAME`.
- Production requires either `ASC_XCODE_CLOUD_PROD_WORKFLOW_ID` or
  `ASC_XCODE_CLOUD_PROD_WORKFLOW_NAME` (it never falls back to the staging
  workflow).

### Xcode Cloud workflow settings in App Store Connect

1. Configure your staging workflow with an archive / TestFlight distribution
   action, and your production workflow with its production archive /
   distribution action.
2. Remove **Branch Changes** and **Git Tag Change** start conditions so GitHub
   Actions is the single trigger (on tag pushes the script also skips creating
   a duplicate run if an active build for that tag is already queued/running).
3. Add a non-secret environment variable named `REQUIRE_RELEASE_TAG` with the
   value `TRUE` to both release workflows.

Because `POST /v1/ciBuildRuns` targets the tag's `scmGitReferences` resource,
Xcode Cloud still populates `CI_TAG` (`staging/v23-12-2026` or `prod/v23-12-2026`). The
post-clone script validates `CI_TAG`, writes the date as `2026.12.23` to
`MARKETING_VERSION`, and uses Xcode Cloud's `CI_BUILD_NUMBER` as
`CURRENT_PROJECT_VERSION`. With `REQUIRE_RELEASE_TAG=TRUE`, a non-tag build
intentionally fails so that a release cannot be created by an ordinary push.
In a workflow without that variable, a build started by hand or from a branch is
named after the date of its commit. The version in `Config.xcconfig` is only used
for local builds.

## Creating an iOS release

For example:

```bash
git tag staging/v23-12-2026
git push origin staging/v23-12-2026

git tag prod/v23-12-2026
git push origin prod/v23-12-2026
```

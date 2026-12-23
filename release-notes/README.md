# Tagged Play Store release notes

Add localized Play Store notes before creating a release tag. The directory name
must match the beta tag and each text filename must be a Google Play locale:

```text
release-notes/
└── v23-12-2026/
    ├── en-US.txt
    └── da-DK.txt
```

Each file must contain between 1 and 500 characters. A `v23-12-2026` tag publishes
these notes to the open-testing `beta` track. A `production-v23-12-2026` tag on the
same commit promotes that beta release and prepares the same notes for production.

The former automatic deployment from the `staging` branch is replaced by this
tagged flow so every Play artifact has a stable, dated name and a
deterministic Android version code.

## Release sequence

```bash
git tag -a v23-12-2026 -m "Wingmate v23-12-2026 open beta"
git push origin v23-12-2026

# After open beta testing succeeds, tag the exact same commit:
git tag -a production-v23-12-2026 v23-12-2026 -m "Promote Wingmate v23-12-2026 to production"
git push origin production-v23-12-2026
```

The production job uses the protected `google-play-production` GitHub
environment. Configure required reviewers for that environment in the repository
settings if production promotion should require manual approval.

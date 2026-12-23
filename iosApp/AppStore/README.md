# App Store submission

- `metadata/<locale>/`: listing texts to paste into App Store Connect (English, Danish, German).
- `review/notes.txt`: notes for App Review.
- `screenshots/<locale>/`:
  - `iphone-*`: iPhone 6.9" (1320 × 2868).
  - `iphone63-*`: iPhone 6.3" (1206 × 2622), the same images scaled down. Apple lists this size as
    the required iPhone size.
  - `ipad-*`: iPad 13" (2064 × 2752).
  - `duo-open-*` and `duo-closed-*`: iPhone Duo (2853 × 2007 and 1398 × 2034), uploaded together as one
    set. They add a "made for iPhone Duo" badge to the product page and are required from April 2027.

The support and privacy URLs, and the starter vocabularies the app downloads, point at the
`main` branch. Merge to `main` before submitting.

Never name other platforms or app stores in the listing, screenshots, release notes, review notes
or the app itself (App Review Guideline 2.3.10).

## In App Store Connect

- [ ] Paste the texts and upload the screenshots. Primary category Utilities, secondary Education.
- [ ] App Review: paste `review/notes.txt` and add a contact name, phone number and email.
- [ ] App Privacy: see below.
- [ ] Age rating questionnaire.
- [ ] EU Digital Services Act trader status.
- [ ] Content rights: the app shows third-party content (ARASAAC pictograms, CC BY-NC-SA, credited in Settings > About).
- [ ] Price Free, and availability.

### App Privacy

These answers must match `iosApp/iosApp/PrivacyInfo.xcprivacy` and `PRIVACY_POLICY.md`. Leave every
other data type unticked.

| Data type | Used for | Linked to the person | Tracking |
|---|---|---|---|
| Coarse Location (country and region) | Analytics | No | No |
| Audio Data | App Functionality | Yes | No |
| Other User Content | App Functionality | Yes | No |
| Product Interaction | Analytics | No | No |

- Product Interaction and Coarse Location come from feature usage reporting (Aptabase). It is off
  until the person turns it on, but still has to be declared.
- Other User Content is text spoken with an ElevenLabs, Azure or Google Cloud voice, and Audio Data
  is a recording for cloning a voice. They go to the person's own account with that service, and
  only when they connect one. Wingmate never receives them.

## Before the production tag

- [ ] Deploy the CloudKit schema for the iCloud container to Production.
- [ ] Set the GitHub variable `ASC_XCODE_CLOUD_PROD_WORKFLOW_ID` or `ASC_XCODE_CLOUD_PROD_WORKFLOW_NAME`.
- [ ] Set `WINGMATE_GOOGLE_IOS_CLIENT_ID` and `WINGMATE_MICROSOFT_CLIENT_ID` in Xcode Cloud; without them Google Drive and OneDrive sharing cannot sign in.
- [ ] On a real iPhone: make a call with Speak into calls and apps turned on.
- [ ] Push `prod/vDD-MM-YYYY` (see `docs/TAG_RELEASES.md`), pick the build in App Store Connect and submit.

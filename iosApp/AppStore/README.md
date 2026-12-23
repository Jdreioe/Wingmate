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

These answers must match `iosApp/iosApp/PrivacyInfo.xcprivacy` and `PRIVACY_POLICY.md`. Feature usage
reporting (Aptabase) is off until the person turns it on, but still has to be declared:

| Data type | Used for | Linked to the person | Tracking |
|---|---|---|---|
| Product Interaction | Analytics | No | No |
| Coarse Location (country) | Analytics | No | No |

Text to be spoken, and voice samples for cloning, go to ElevenLabs, Azure or Google Cloud only when
someone connects their own account there. Wingmate never receives them. The cautious answer is to declare these too,
and then add them to the privacy manifest:

| Data type | Used for | Linked to the person | Tracking |
|---|---|---|---|
| Other User Content | App Functionality | Yes | No |
| Audio Data | App Functionality | Yes | No |

## Before the production tag

- [ ] Deploy the CloudKit schema for the iCloud container to Production.
- [ ] Set the GitHub variable `ASC_XCODE_CLOUD_PROD_WORKFLOW_ID` or `ASC_XCODE_CLOUD_PROD_WORKFLOW_NAME`.
- [ ] Set `WINGMATE_GOOGLE_IOS_CLIENT_ID` and `WINGMATE_MICROSOFT_CLIENT_ID` in Xcode Cloud; without them Google Drive and OneDrive sharing cannot sign in.
- [ ] On a real iPhone: make a call with Speak into calls and apps turned on.
- [ ] Push `prod/vDD-MM-YYYY` (see `docs/TAG_RELEASES.md`), pick the build in App Store Connect and submit.

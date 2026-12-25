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
- `creative/<locale>/`: the optional creative assets. `header.png` (3840×1646) is the product page
  header, `search-results.png` (3840×2560) the search results image. The logo and text stay inside
  Apple's safe areas. The phone shows a real app screen.

The support, privacy and age suitability URLs, and the starter vocabularies the app downloads, point at the
`main` branch. Merge to `main` before submitting.

Never name other platforms or app stores in the listing, screenshots, release notes, review notes
or the app itself (App Review Guideline 2.3.10).

## In App Store Connect

- [ ] Paste the texts and upload the screenshots. Primary category Utilities, secondary Education.
- [ ] Optional: upload `creative/<locale>/` under Asset Library → + → Upload Creative Assets, then
  choose them for the header and the search results in each language.
- [ ] App Review: paste `review/notes.txt` and add a contact name, phone number and email.
- [ ] App Privacy: see below.
- [ ] Age rating: see below.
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

### Age rating

`AGE_SUITABILITY.md` explains these answers to families. Put its address in Age Suitability URL.

With these answers the rating should be 9+.

| Question | Answer | Why |
|---|---|---|
| Parental Controls | Yes | Settings > Parental controls: a code, hidden drawings, and symbol search on or off |
| Mature or Suggestive Themes | Infrequent | Symbol search has drawings about abuse |
| Sexual Content or Nudity | None | Hidden in symbol search unless someone turns it on in Parental controls |
| Graphic Sexual Content and Nudity | None | The same. Any other answer cannot be published on the App Store |
| Cartoon or Fantasy Violence | Infrequent | Symbol search has drawings for words such as "hit" and "shoot" |
| Realistic Violence, and Prolonged Graphic or Sadistic Realistic Violence | None | Simple line drawings only |
| Guns or Other Weapons | Infrequent | Symbol search has drawings of weapons |
| Alcohol, Tobacco, or Drug Use or References | None | Only words and symbols to talk with, such as "beer" and "wine" |
| Medical or Treatment Information, and Health or Wellness Topics | None | Words for medicine and pain, but no advice |
| User-Generated Content | No | Screens are only shared with people someone chooses |
| Unrestricted Web Access | No | Links open in the device's own browser |

Three answers are a judgement: Sexual Content or Nudity, Alcohol, and Medical. App Review could read
any of them as Infrequent, and each would make the rating 13+. `review/notes.txt` tells App Review
about the drawings and the switch.

## Before the production tag

- [ ] Deploy the CloudKit schema for the iCloud container to Production.
- [ ] Set the GitHub variable `ASC_XCODE_CLOUD_PROD_WORKFLOW_ID` or `ASC_XCODE_CLOUD_PROD_WORKFLOW_NAME`.
- [ ] Set `WINGMATE_GOOGLE_IOS_CLIENT_ID` and `WINGMATE_MICROSOFT_CLIENT_ID` in Xcode Cloud; without them Google Drive and OneDrive sharing cannot sign in.
- [ ] On a real iPhone: make a call with Speak into calls and apps turned on.
- [ ] Push `prod/vDD-MM-YYYY` (see `docs/TAG_RELEASES.md`), pick the build in App Store Connect and submit.

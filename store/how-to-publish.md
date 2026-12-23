# Putting AOD Lyrics on Google Play

1. **Make a developer account** at https://play.google.com/console/signup. It costs $25 once and
   Google checks your ID, which can take a few days.
2. **Create the app**: name, English, App, Free.
3. **Fill in App content** with [play-console-answers.md](play-console-answers.md).
4. **Fill in the store listing** with [listing.md](listing.md) and the pictures in `graphics`.
5. **Upload the app**: Testing > Closed testing > Create release, then choose
   `AodLyrics-PlayStore.aab` from the project folder. When asked about app signing, let Google
   create the key.
6. **Add testers**: at least 12 Gmail addresses. Send them the link Play Console gives you. Each one
   must tap *Become a tester* and stay in for 14 days in a row.
7. **After 14 days**: Dashboard > Apply for production. Google asks a few questions about the test,
   then reviews the app, usually within a week.

Personal accounts made before 13 November 2023, and organisation accounts, can skip step 6.

## Good to know

- The Play version and the GitHub version have the same name but different signatures, so a phone can
  only have one. Anyone moving over uninstalls the GitHub one first. *Back up settings and lyrics* in
  Settings keeps their things.
- **Biggest risk: lyrics.** They belong to songwriters and publishers, and LRCLIB has no licence from
  them. Many lyrics apps are on Play, but Google can remove one if a publisher complains.
- For every update: raise both lines in `version.properties`, build, upload the new file.

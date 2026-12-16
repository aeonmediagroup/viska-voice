# Building the Google Play bundle

Set up JDK 17 and the Android SDK as described under "Build from source" in the README, then:

```sh
cd android
./gradlew bundleRelease          # app/build/outputs/bundle/release/app-release.aab
```

- The bundle is signed with the release keystore from the git-ignored `android/keystore/keystore.properties`
  (the upload key when Play App Signing is on). Without that file the bundle is unsigned.
- Bundle tasks use the `play` distribution channel (`BuildConfig.SELF_UPDATE_CHECK = false`): the
  in-app link to the website download is hidden. APK builds use `direct`. Override with
  `-PviskaChannel=play|direct`.
- Raise `versionCode` for every upload. Native debug symbols are in
  `app/build/outputs/native-debug-symbols/release/native-debug-symbols.zip`.
- Play requires target API 36 and 16 KB page-size aligned native libraries; both are set in
  `app/build.gradle.kts`.

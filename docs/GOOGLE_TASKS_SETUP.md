# Google Tasks setup

The app connects to Google Tasks through Google Play services. No client ID or secret goes in the app: Play services matches the app by package name and signing certificate, so the OAuth client must be registered in Google Cloud for that exact pair.

## 1. Google Cloud project

1. Open https://console.cloud.google.com and create or select a project.
2. APIs & Services → Library → search "Google Tasks API" → Enable.

## 2. OAuth consent screen

1. APIs & Services → OAuth consent screen.
2. User type: External. Fill in the app name and support email.
3. Scopes → Add `https://www.googleapis.com/auth/tasks`.
4. Test users → add the Google account(s) that will connect.

While the app is in Testing mode, refresh grants expire after 7 days, so the account must reconnect weekly. Publish the app to production (or move it out of Testing) to avoid this.

## 3. Android OAuth client

1. APIs & Services → Credentials → Create credentials → OAuth client ID → Android.
2. Package name: `com.ishay.summery`
3. SHA-1 of the signing certificate. For a debug build, print it with:

   ```
   keytool -list -v -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey
   ```

   The debug SHA-1 used so far is `48:84:9D:D1:8E:F3:03:22:DD:3F:5F:B5:B8:B9:03:C8:3E:01:17:40`.
   If the debug keystore is regenerated, the SHA-1 changes and the client must be updated.
4. For release builds, add the release keystore's SHA-1 as a second Android client (or the same client, as a second certificate fingerprint).

## 4. Connect in the app

Settings → Task accounts → Google Tasks → Connect. Choose the test account and grant access to Google Tasks.

Disconnecting revokes the grant at Google. Reconnecting asks for consent again.

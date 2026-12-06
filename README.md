# RYUKO REMOTE — consent-based live screen viewing

Visible, owner-approved Android screen sharing only. No remote taps, typing, hidden capture, or permission bypasses.

- `app/`: Android TARGET application.
- `server/`: WebSocket relay for pairing and JPEG frame relay.
- `host/index.html`: browser HOST page; host separately over HTTPS.

## Deploy the relay
Android and HOST use `wss://ryuko-remote-server.onrender.com/`. Redeploy the `server/` directory to the Render service:
- Root directory: `server`
- Build command: `npm install`
- Start command: `npm start`

Then visit `https://ryuko-remote-server.onrender.com/health`. It must return JSON with `"version":3`.

## Host page
Host `host/index.html` as a static HTTPS site (for example GitHub Pages). Render's relay root is not the host webpage.

## Build and test
Open the project in Android Studio and build `:app:assembleDebug`, or push it to the Android repository's `master` branch to run the included workflow.
1. Deploy the updated relay and verify health version 3.
2. Host the HTML page over HTTPS.
3. Install/open TARGET and note its six-digit code.
4. Enter the code on HOST and request viewing.
5. Approve pairing on TARGET.
6. Approve the separate Android screen-sharing prompt.
7. View frames on HOST. Stop using the persistent RYUKO notification or Android screen-sharing indicator.

A pairing code is not strong authentication; share it only with a trusted viewer. TARGET owner approves both stages and can stop sharing. Relay forwards frames and does not intentionally save them.

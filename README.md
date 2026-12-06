# RYUKO REMOTE — Live View Source

This package is a consent-based live-screen-viewing starter.

- TARGET: Android app with pairing approval, Android MediaProjection permission prompt, visible foreground notification, and a stop button.
- HOST: browser page for pairing and viewing approved JPEG frames.
- SERVER: WebSocket relay that forwards frames only for an approved pairing session.
- No remote taps, typing, file access, camera, microphone, or hidden monitoring.

The Android source has not been compiled in this environment. Treat this as source code for testing, not a verified APK. Open `android/` in Android Studio or use the included GitHub Actions workflow.

Run the server with `cd server && npm install && npm start`. Serve `host/` over HTTPS and set `WS_URL` in `host/index.html` to the server's secure WebSocket URL.

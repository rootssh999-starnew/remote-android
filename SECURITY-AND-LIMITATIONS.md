# Security and limitations

1. Screen capture requires Android's system MediaProjection consent prompt for each session.
2. The foreground notification remains visible while sharing.
3. TARGET can stop sharing from its app at any time.
4. The package does not contain remote taps, keyboard input, file browsing, camera, microphone, or stealth functions.
5. This is a source starter and has not been compiled or end-to-end tested here. Test on a spare device and inspect the relay logs before using it.
6. The relay currently uses short-lived six-digit pairing codes. For a public deployment, add TLS termination, rate limiting, authenticated sessions, and stronger host identity checks.

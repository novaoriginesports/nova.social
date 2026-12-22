# NOVA MUSIC

NOVA MUSIC is a full music-player app with its own NOVA visual identity, crimson-and-charcoal design system, Android launcher mark, home wordmark, download location and companion TV/Wear OS branding.

## Android experience

- NOVA MUSIC Home has its own NOVA wordmark and NOVA AI entry point. Search remains a separate destination.
- YouTube Music playback, background playback, queues, playlists, local files, offline downloads, SMB/WebDAV, synced lyrics, crossfade, Automix/equalizer and existing integrations are retained.
- New offline downloads go to `Music/NOVA MUSIC`. The app continues to scan the previous `Music/BitChord` folder so existing songs are not lost.
- Music recognition is available from Search: audio is fingerprinted on-device and only the compact fingerprint is sent to Shazam for matching. Recognition requires internet; the raw microphone recording is not saved.
- NOVA AI includes online chat when the NOVA gateway is configured, plus an optional Qwen 2.5 0.5B GGUF model for on-device offline inference after download.
- NOVA AI Music Studio can propose playlists or DJ sets, resolve suggestions to real YouTube Music tracks, preview existing-playlist edits and save approved changes to the signed-in library.

## App identity and compatibility

The visible product name, Home branding, theme, launcher and notification marks, application class, Android themes, Watch/TV labels and download folder are NOVA MUSIC.

The production Android application ID and internal source namespace are intentionally retained as `com.music.bitchord` during this transition. The existing app identity is used by installed builds, Wear OS communication and the official addon-authentication integration. Changing it now would create a separate install and can break those integrations; it is not the displayed app name.

## Build and verification

The pull-request check runs Android unit tests and builds one optimized ARM64 QA APK with the production application ID plus a QA suffix. It is debug-signed for QA and is **not** an update for an existing production-signed install.

The official release workflow is tag-triggered (`v*`). It validates the original release keystore, builds one production ARM64 APK and publishes the canonical asset `NOVA-MUSIC-arm64.apk`. The original signing credentials must be configured by the repository owner before a production update can be published.

## Upstream and license

NOVA MUSIC retains the GPL-3.0 license and credits [BitChord](https://github.com/kushagrasinghx/BitChord) and [PikaMusic](https://github.com/sauravverse1-ship-it/PikaMusic), both GPL-3.0 projects. Upstream notices and attribution remain with derived code.

The app is not affiliated with YouTube, Google or Shazam. Third-party matching and integrations depend on their respective services.

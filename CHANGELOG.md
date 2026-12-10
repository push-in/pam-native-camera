# Changelog

## 0.1.3 - 2026-12-10

- Android: photos, videos and code scanning follow a rotation that happens while the camera is
  open. PAM's Activity handles rotation in place, so the CameraX use cases kept the rotation of
  the moment they were bound: a photo taken after turning the device came out sideways in its
  EXIF orientation, and code boxes reached PHP in the old frame. The view now updates their
  target rotation when the display turns and, for a locked orientation, from the device, only
  while it is in a window; display callbacks that are not a turn (refresh rate, HDR) leave it as
  it is. The capture event's `orientationDegrees` reports the media's real rotation (the
  clockwise degrees that turn it upright) instead of 0.

## 0.1.2 - 2026-12-08

- Installs with PAM Native 1.x: `pushinbr/pam-native` accepts `^0.8 || ^0.9 || ^0.10 || ^1.0`,
  and the plugin manifest accepts cores below 2.0.0. No code change since 0.1.1.

## 0.1.1 - 2026-08-23

- Android camera completion failures are reported distinctly (#1).

## 0.1.0 - 2026-08-23

- Initial professional camera API for PAM Native 0.8 and PHP 8.5.
- Added device discovery, format selection, photo/video capture, focus, zoom, exposure, HDR, stabilization, code scanning and native frame-processor contracts.

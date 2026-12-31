# Changelog

## 0.1.4 - 2026-12-31

### Changed

- Android: CameraX 1.6.1 → 1.7.0 (all six `androidx.camera` artifacts), together with
  `pushinbr/pam-native-media` and `pushinbr/pam-native-scanner`, so an app that installs more than
  one of them runs the CameraX version each was tested with. Camera ids are read with the stable
  `Camera2Interop.getCameraId()` instead of `Camera2CameraInfo`, which 1.7.0 deprecates; the ids
  are the same Camera2 ids as before. CameraX 1.7.0 needs `compileSdk` 36, which PAM Native
  already uses.

### Tests

- Android: an emulator contract for a 180-degree turn of the display (portrait to upside-down
  portrait) while the camera is open: the next photo comes out rotated 180 degrees. Such a turn
  changes only the window configuration, so the Activity gets no `onConfigurationChanged`, but
  its views do, and the camera view already moved its target rotation there since 0.1.3. The
  source comment that said otherwise is corrected. No behaviour change.

### Fixed

- `permission()` and `requestPermission()` complete when the platform call fails. The PHP side
  used to decode the failure message as a wire map, so the callback never ran and the app got a
  "Wire payload is truncated." error instead. A failed query now completes with `NotDetermined`,
  and a failed request with `Denied`, as when the platform answers without a value.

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

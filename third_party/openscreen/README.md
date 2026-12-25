# Open Screen (Google's open Cast library)

No code of it is in the app. From https://chromium.googlesource.com/openscreen the desktop app takes:

- the two public root certificates of Google Cast (`cast/common/certificate/cast_root_ca_cert_der-inc.h` and
  `eureka_root_ca_der-inc.h`), as `desktop/src/main/resources/cast/*.der`
- the field numbers of `cast_channel.proto` and the rules for telling a genuine device, written anew in
  `DesktopCastWire.kt` and `DesktopCastTrust.kt`

`LICENSE` is its license, BSD-3-Clause.

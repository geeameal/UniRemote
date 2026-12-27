# Infrared protocol and data provenance

UniRemote's NEC timing encoder is original Kotlin code. It sends one standard
38 kHz NEC frame (9 ms leader mark, 4.5 ms leader space, 32 little-endian
bits, 560 µs marks, short/long spaces, final mark) using Android's
[ConsumerIrManager](https://developer.android.com/reference/android/hardware/ConsumerIrManager).
There is no network dependency and no automatic command transmission.

The captured device/command values are adapted from two Flipper-IRDB files
distributed under [CC0 1.0](https://github.com/Lucaslhm/Flipper-IRDB/blob/main/LICENSE).
Credit to the original capture contributors:

- [Devant, unknown model](https://github.com/Lucaslhm/Flipper-IRDB/blob/main/TVs/Devant/Devant_Unknown_Model.ir)
  (file blob SHA `4e00384d56ecddf492932bd7309233e677779e71`).
- [Hisense 32A4HAU](https://github.com/Lucaslhm/Flipper-IRDB/blob/main/TVs/Hisense/Hisense_32A4HAU.ir)
  (file blob SHA `c61d4f07309d90c1e6be24cf07855db9465bf60b`, contributor sealldeveloper).

Only normal TV controls are included. The Devant profile includes additional
candidate buttons (input, home, menu, channel, number pad) from the Hisense
capture, which shares the same address and core buttons. Hisense 32A4HAU
uses a distinct play/pause command. The Devant capture does not identify
its model; the Devant 43A3FS and all other models remain **unverified**
until a user sees the TV respond. A successful Android transmission does
not prove a TV received the command. No claim of brand affiliation.

Wi-Fi VIDAA remote authentication remains a separate task. IR profiles
do not implement, bypass or substitute for network authentication.

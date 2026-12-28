# AVA — Persian Voice to Text
آوا؛ تبدیل ویس به متن فارسی

Offline Android speech-to-text for Persian class recordings (with English terms), powered by Telegram's TinyASR (en-fa model). File input only — no microphone. Audio never leaves the phone.

Features: dark navy glass UI, live word-by-word transcript, progress + cancel, search, timestamped paragraphs, player with speed control, export DOCX/PDF/SRT/TXT/Copy, share-from-Telegram (ACTION_SEND/VIEW), history.

Build: JDK 17, Android SDK 34, NDK 26, Rust android targets. `./build.sh` builds native libs then `assembleDebug`.
License: GPL-3.0 (TinyASR is GPL-3.0).

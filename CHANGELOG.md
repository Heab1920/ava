# Changelog
## 1.3.3
### New
- HeabNest brand: new AVA logo (orange AVA + audio waveform + nest) as an adaptive icon on a warm cream background, with a themed monochrome variant; the in-app logo and About card use the new artwork.
- Default color is now HeabNest burnt orange ("Nest"), with a neutral charcoal / warm cream base so the accent stays clean. Other colors remain; anyone who never picked a color moves to Nest.
- About: HeabNest brand and tagline, Telegram / Instagram / GitHub links that open in the browser, and the USDT (TRC20) support address (tap to copy).
- Transcribing screen: listen to the file while it is being transcribed (play/pause, speed, seek). Playback and the seek bar stop at the part already transcribed; the rest is dimmed with a marker at the exact edge, and playback waits there and continues by itself as more text arrives.
- Tap any word in the live text to play from that word, like the finished transcript; only the word being played is highlighted.
- The live text no longer scrolls by itself; picking a spot on the player bar scrolls the text to that spot and plays from there. Live text is laid out in paragraphs.
### Fixes
- Color list order: Nest is first, then Dynamic and the rest, with labels matching the swatches.

## 1.2.0 (test build)

### Fixes
- Starting a new file right after cancelling no longer lets two transcriptions share the engine (crash fix).
- A model copy cut short on first run is redone instead of loading a broken model.
- The audio decoder is always released, even when a file fails half-way.
- Subtitle/time formatting always uses Latin digits (valid SRT on Persian phones).
- Cloud backup is off: history and settings never leave the phone.

### New
- Transcription runs in the background (foreground service with progress notification and Cancel); you can leave the app.
- Play other recordings while a file is being transcribed; several files queue up.
- Join words the model split ("دو سه" → "دوست") from the correction dialog, with the same fix applied across the transcript.
- History: long-press to select one or many, then delete together.
- Speed/accuracy profiles now differ clearly: Fast = beam 1 without dictionary, Balanced = beam 3, Accurate = beam 8.
- Color choices (Dynamic / Material You, Ocean, Violet, Emerald, Rose, Amber) and a refreshed look.
- Redesigned player: ±10 s, play/pause, speed, seek bar.
- Live transcript follows new words; progress shows what the engine has actually decoded.

### Changes
- Update check: Settings → Updates checks GitHub Releases for a newer version (and once a day automatically, can be turned off) and offers the download. This is the only network use (INTERNET permission); transcription stays offline.
- Launcher icon is the original AVA artwork as an adaptive icon, so the launcher shapes it (circle, squircle…) instead of showing a square; themed icon supported.
- Files tab removed; the word "class" removed from the UI.
- Persian UI keeps the same left/right layout and only right-aligns text; About section in Persian.
- English home no longer shows "Persian Voice to Text" twice.
- Reproducible build: Gradle wrapper, scripts/fetch-models.sh, build.sh without fixed paths; unit tests.

## 1.1.0
- **پروفایل سرعت و دقت** (تنظیمات): سریع (beam 1)، متعادل (beam 2، پیش‌فرض)، دقیق (beam 4). قبلاً همیشه beam 1 بود.
- **اصلاح کلمه**: روی هر کلمه در متن انگشت را نگه دارید، شکل درست را بنویسید؛ موارد مشابه در بقیه‌ی متن هم پیدا و (با تأیید) اصلاح می‌شوند. علائم نگارشی هر کلمه و زمان‌بندی‌اش حفظ می‌شود.
- **دیکشنری شخصی**: کلمه‌های اصلاح‌شده ذخیره می‌شوند و در تبدیل‌های بعدی به‌عنوان کلیدواژه به مدل داده می‌شوند (context biasing).
- **تم روشن** و حالت «مثل سیستم».
- **رابط کاربری فارسی** (پیش‌فرض) و راست‌به‌چپ کامل، با امکان انتخاب انگلیسی.
- «See all» در صفحه‌ی خانه حالا به تاریخچه می‌رود.

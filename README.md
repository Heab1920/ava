<p align="center"><img src="docs/images/logo.webp" width="160" alt="AVA logo"></p>

# AVA — آوا؛ تبدیل ویس به متن فارسی

**Persian Voice to Text, fully offline.**

آوا فایل صوتی فارسی را روی خود گوشی به متن تبدیل می‌کند؛ بدون اینترنت و بدون ارسال فایل به سرور.

![AVA Android UI](docs/images/android-ui.webp)

## Features | امکانات

- تبدیل ویس به متن فارسی به‌صورت کامل آفلاین
- تشخیص گفتار فارسی با مدل سبک ۳۴ مگابایتی
- نمایش زنده‌ی کلمه‌به‌کلمه و هایلایت هنگام پخش
- پخش‌کننده با جلو و عقب زدن و تنظیم سرعت
- جستجو داخل متن با هایلایت نتیجه‌ها
- ذخیره‌ی خروجی TXT و DOCX و کپی در کلیپ‌بورد
- اشتراک مستقیم فایل صوتی از تلگرام و واتساپ به برنامه
- هیستوری تبدیل‌های قبلی

## Download | دانلود

APK را از بخش Releases همین مخزن دانلود کنید.

## Build | ساخت

مدل‌ها را طبق `android/app/src/main/assets/models/README.md` دانلود کنید، سپس:

```bash
cd android
./gradlew assembleDebug
```

## Roadmap | برنامه‌ی آینده

- پروفایل اصطلاح‌های تخصصی هر درس و موضوع
- اصلاح کلمه‌ها توسط کاربر و اشتراک‌گذاری اصلاح‌ها

## Credits

By **Arian Zoraghy Khajeh** ([@Heab1920](https://github.com/Heab1920)) — arianrobn17@gmail.com

Powered by [TinyASR](https://github.com/dkaraush/tinyasr) (Telegram) — GPL-3.0

## License

GPL-3.0 — see [LICENSE](LICENSE).

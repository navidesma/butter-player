<div dir="rtl" lang="fa">

<p align="center">
  <img src="assets/readme/app-icon.png" width="76" height="76" alt="نشان برنامهٔ باتر پلیر">
</p>

<h1 align="center" lang="en" dir="ltr">Butter Player</h1>

<p align="center"><strong>پخش ویدیو، روان و بی‌دردسر</strong></p>

<p align="center">
  <a href="https://github.com/navidesma/butter-player/releases/latest/download/butter-player.apk"><img src="assets/readme/download-apk-fa.svg" width="172" height="48" alt="دانلود برنامه"></a>
</p>

<p align="center" dir="rtl">
  <a href="https://github.com/navidesma/butter-player/releases">نسخه‌های منتشرشده</a>
  · <a href="https://navidesma.com/fa/projects/butter-player">صفحهٔ فارسی برنامه</a>
  · <a href="README.md" lang="en" dir="ltr">English README</a>
  · <a href="https://navidesma.com/projects/butter-player">صفحهٔ انگلیسی برنامه</a>
</p>

<p align="center">
  <img src="assets/readme/banner-fa.svg" width="640" alt="تصویر صبحانه با نان سنگک، چای و کره">
</p>

یک پخش‌کنندهٔ سبک اندروید برای ویدیوهایی که روی گوشی یا تبلت‌تان دارید. برنامه ویدیو را اول با سخت‌افزار دستگاه دیکود می‌کند. زیرنویس فارسی هم با قلم وزیرمتن از قبل آمادهٔ استفاده است.

**اندروید ۱۰ به بالا · فایل نصب ۴٫۷ مگابایتی · سازگار با دستگاه‌های ARM و x86، چه ۳۲ بیتی و چه ۶۴ بیتی**

## نمای برنامه

<p align="center">
  <a href="assets/readme/playback.jpg"><img src="assets/readme/playback.jpg" width="68%" alt="پخش افقی روی تبلت با نوار زمان، دکمهٔ چرخش و منوی انتخاب صدا و زیرنویس."></a>
  <a href="assets/readme/library.jpg"><img src="assets/readme/library.jpg" width="30%" alt="کتابخانهٔ ویدیوها با مسیر پوشه‌ها، پیش‌نمایش و میزان پیشرفت تماشا."></a>
</p>

<p align="center">
  <a href="assets/readme/persian-subtitles.jpg"><img src="assets/readme/persian-subtitles.jpg" width="68%" alt="دو خط زیرنویس فارسی با قلم وزیرمتن روی ویدیوی تمام‌صفحه."></a>
  <a href="assets/readme/tracks.jpg"><img src="assets/readme/tracks.jpg" width="30%" alt="زیرنویس فارسی فعال در منوی انتخاب صدا و زیرنویس، همراه گزینه‌های افزودن زیرنویس جداگانه."></a>
</p>

## امکانات پخش

- **دیکود سخت‌افزاری.** فایل‌های MP4 و MKV با کُدک H.264 یا HEVC در صورت پشتیبانی دستگاه پخش می‌شوند. اگر سخت‌افزار نتواند فایل را پخش کند و خود دستگاه دیکودر نرم‌افزاری سازگار داشته باشد، می‌توانید استفاده از آن را برای همان نوبت تأیید کنید.
- **زیرنویس فارسی، آمادهٔ استفاده.** قلم وزیرمتن و نمایش راست‌به‌چپ از قبل تنظیم شده‌اند. کافی است زیرنویس ویدیو یا فایل زیرنویس دلخواهتان را از میان قالب‌های SRT، WebVTT، ASS و SSA انتخاب کنید.
- **کتابخانه و ادامهٔ تماشا.** ویدیوها را در پوشه‌ها پیدا کنید یا نام فایل را جست‌وجو کنید. دفعهٔ بعد پخش با همان صدا و زیرنویس، از همان‌جایی ادامه پیدا می‌کند که رهایش کرده‌اید.
- **کنترل با اشاره.** با کشیدن انگشت در ویدیو جلو و عقب بروید، با دو ضربه پنج ثانیه جابه‌جا شوید و با نگه‌داشتن انگشت، ویدیو را با سرعت دوبرابر ببینید. کشیدن عمودی هم روشنایی یا صدا را تنظیم می‌کند.
- **پنجرهٔ شناور و پخش صدا در پس‌زمینه.** هنگام کار با برنامه‌ای دیگر، ویدیو را در پنجرهٔ کوچک ببینید یا پخش صدا در پس‌زمینه را از تنظیمات فعال کنید.
- **به‌روزرسانی از داخل برنامه.** برای بررسی نسخهٔ تازه، مسیر <span dir="ltr" lang="en">Settings → Updates</span> را باز کنید. برنامه فایل نصب را بررسی می‌کند و اندروید برای نصب از شما تأیید می‌گیرد.

## ساخت از کد منبع

برای ساخت برنامه به JDK 24 و Android SDK Platform 36.1 نیاز دارید. مسیر SDK را در `ANDROID_HOME` یا فایل `local.properties` تنظیم کنید و این دستور را با Gradle Wrapper اجرا کنید.

<pre dir="ltr"><code>.\gradlew.bat :app:assembleDebug</code></pre>

خروجی در مسیر `app/build/outputs/apk/debug/app-debug.apk` قرار می‌گیرد و با نام **Butter Player Dev** نصب می‌شود. برای جزئیات ساخت، امضا و آزمون‌ها به [یادداشت‌های توسعه](DEVELOPMENT.md) و برای برنامهٔ توسعه به [نقشهٔ راه](ROADMAP.md) مراجعه کنید.

## مجوز

کد برنامه با [مجوز MIT](LICENSE) منتشر می‌شود. قلم وزیرمتن با [مجوز SIL Open Font نسخهٔ ۱٫۱](app/src/main/resources/META-INF/Vazirmatn-OFL.txt) در برنامه قرار دارد.

</div>

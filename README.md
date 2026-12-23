# SIFOX RAP STUDIO

استوديو راب كامل على هاتف Android: تسجيل، أوتوتيون، مكساج، صناعة إيقاع، وماسترينغ. يعمل دون إنترنت. تطوير **SIFOX**.

*Studio de rap complet pour Android, en arabe et en français, 100 % hors ligne.*

| المسارات | الإيقاع | المؤثرات | البيانو |
|---|---|---|---|
| ![](docs/screens/tracks.png) | ![](docs/screens/drums.png) | ![](docs/screens/fx.png) | ![](docs/screens/piano.png) |

## ماذا يفعل

- **تسجيل** 48 kHz / 32-bit float دون معالجة الهاتف، مع عدّ تمهيدي وتعويض تأخر الميكروفون (قياس حقيقي بالنقرات من الإعدادات). التسجيل المقطوع بسبب إغلاق التطبيق يُسترجع عند فتح المشروع.
- **Auto-Tune** لحظي (كشف YIN وإعادة تركيب TD-PSOLA) مع 14 مقاماً، منها الراست والبياتي والصبا والسيكاه بأرباع النغمات.
- **تصحيح النغمات بعد التسجيل**: محرر يعرض كل نغمة وتُسحب باليد.
- **15 معالجاً لكل مسار**: Auto-Tune، Noise Reduction، Pitch Shift، De-Esser، Equalizer، Compressor، Vocal Enhancer، Distortion، Vocal Doubler، Harmony، Chorus، Flanger، Delay، Echo، Reverb.
- **محركات** Vocal / Clean / Rap / Mastering: تقيس التسجيل أو المكس ثم تضبط المؤثرات وفق القياس.
- **مسارات متعددة** مع قص وتقسيم ودمج وتحريك وتراجع، ومحاذاة مع الإيقاع، وتغيير السرعة دون تغيير الطبقة.
- **Drum Machine** من 12 خانة، **Piano Roll** للباص واللحن، و11 آلة مولَّدة.
- **مكتبة**: 18 إيقاعاً و54 لوب و72 صوتاً مفرداً في 6 أنماط (Algerian Trap، Drill DZ، Rai Rap، Boom Bap، Lo-Fi، Melodic Rap)، مع استيراد ملفاتك.
- **تصدير** WAV (16/24/32-bit) وMP3 حتى 320 kbps: الأغنية كاملة، الصوت وحده، أو الإيقاع وحده.

## حدود يجب معرفتها

- لا يوجد ذكاء اصطناعي في التطبيق. المحركات قواعد هندسية مبنية على قياسات.
- أصوات المكتبة مولَّدة برمجياً وليست تسجيلات لآلات حقيقية. الگصبة والدربوكة مثلاً محاكاة.
- الأوتوتيون يعمل على صوت واحد (غناء أو راب)، وليس على كورال أو أغنية كاملة.
- السماع المباشر مع Auto-Tune يضيف نحو 35 ms فوق تأخر الهاتف. يمكن إيقاف FX في السماع، والتسجيل نفسه يُحفظ دائماً نظيفاً. إزالة الضجيج لا تُطبَّق في السماع المباشر، بل عند التشغيل والتصدير.
- سماعات Bluetooth تأخرها كبير. للتسجيل استعمل سماعات سلكية.
- يتوقف التسجيل ويُحفظ إذا غادرت التطبيق، لأن Android يقطع الميكروفون عن التطبيقات في الخلفية.

## بناء APK

يلزم JDK 17 أو أحدث وAndroid SDK (المنصة 36، وNDK 27.2.12479018، وCMake 3.22.1).

```bash
./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

دون حاسوب: كل دفع إلى GitHub يبني الملف في تبويب **Actions**، تحت اسم `SIFOX-RAP-STUDIO-apk`.

### التوقيع للنشر

دون مفتاح خاص يُوقَّع الملف بمفتاح التطوير الخاص بجهاز البناء: يصلح للتجربة، لكن نسخة من جهاز آخر لن تُثبَّت فوقه. قبل النشر أنشئ مفتاحك واحتفظ بنسخة منه:

```bash
keytool -genkeypair -v -keystore sifox.jks -alias sifox -keyalg RSA -keysize 4096 -validity 10000
```

ثم أنشئ `keystore.properties` في جذر المشروع (مستثنى من Git):

```properties
storeFile=sifox.jks
storePassword=...
keyAlias=sifox
keyPassword=...
```

## الاختبارات

```bash
./gradlew engineTest          # قياسات محرك C++: النغمة، الضجيج، التأخير، LUFS...
./gradlew testDebugUnitTest   # التطبيق كاملاً فوق المحرك الحقيقي مع ميكروفون محاكى
./gradlew connectedDebugAndroidTest   # على هاتف أو محاكٍ موصول: تسجيل وتشغيل وتصدير واستيراد
```

## البنية

| المكان | المحتوى |
|---|---|
| `app/src/main/cpp/engine` | محرك الصوت (C++17): المؤثرات، المزج، التسلسل، الآلات، أدوات التحرير |
| `app/src/main/cpp/device_oboe.cpp` | الصوت على الهاتف عبر Oboe |
| `app/src/main/cpp/jni.cpp` | الجسر إلى Kotlin |
| `app/src/main/java/.../model` | المشروع، التحرير، الحفظ المحلي |
| `app/src/main/java/.../library` | أنماط الإيقاع |
| `app/src/main/java/.../ui` | الواجهة (Jetpack Compose) |

كل نص في `res/values` (عربي) و`res/values-fr` (فرنسي).

## الرخص

- [LAME 3.100](https://lame.sourceforge.io) لترميز MP3، رخصة LGPL، مكتبة مشتركة منفصلة (`libmp3lame.so`) ومصدرها في `app/src/main/cpp/third_party/lame`.
- [Oboe](https://github.com/google/oboe)، رخصة Apache 2.0.

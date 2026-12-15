# Дагуул (Daguul)

**Монгол хэлээр таны дууг дагадаг үнэгүй суфлёр (телепромптер).** [English below](#english)

Камерынхаа дэргэд утсаа тавиад скриптээ уншаарай. Текст таны дууг дагаж өөрөө хөдөлнө. Өөрийнхөөрөө нэмж ярьвал хүлээнэ,
скрипт рүүгээ эргэж ороход гүйцэж ирнэ. Интернэт, бүртгэл, зар сурталчилгаа байхгүй.

<p>
<img src="docs/images/reading.png" width="640" alt="Унших дэлгэц">
</p>

## Юу хийж чадах вэ

- **Дууг тань дагана.** Үгчлэн унших албагүй: үг солих, алгасах, нэмж ярихад зүгээр.
- **Гар хүрэхгүй.** Нэг хэсэг дуусахад дараагийнх нь өөрөө гарч ирнэ.
- **Компьютероосоо бичнэ.** Нэг Wi-Fi дээр байхад браузераасаа скриптээ шууд илгээнэ. Word (.docx), .txt файл ч болно.
- **Шилэн суфлёрт** зориулж текстийг толин тусгалаар харуулна.
- **Дуу дагахгүйгээр** тогтмол хурдаар эсвэл гараар гүйлгэж болно.

## Суулгах

Android 10 ба түүнээс дээш, 64 битийн утас хэрэгтэй. Сүүлийн жилүүдийн ихэнх утсанд тохирно. iPhone дээр одоогоор ажиллахгүй.

1. Утсаараа [Releases](https://github.com/Kizaialt/daguul/releases/latest) хуудсыг нээж `.apk` файлыг татна (67 МБ орчим).
2. Файлаа нээнэ. Утас «үл мэдэгдэх эх сурвалж»-ийн зөвшөөрөл асуувал зөвшөөрнө.
3. Аппаа нээгээд жишээ скриптийг чангаар уншиж үзээрэй. Микрофон ашиглах зөвшөөрөл асууна.

## Скрипт бичих

```
# Танилцуулга
Сайн байна уу, найзуудаа! Өнөөдөр шинэ камераа танилцуулъя.

((энд камераа харуулна))

# Зургийн чанар
Эхлээд өдрийн гэрэлд авсан бичлэгээ үзье.
```

- `#` тэмдэгтэй мөр шинэ хэсэг эхлүүлнэ.
- `((…))` доторх нь өөртөө зориулсан тэмдэглэл. Дэлгэцэд харагдана, дуу дагахгүй.
- Өгүүлбэр бүрд нэг, хоёр урт, онцлог үг байвал текст илүү сайн дагана.

## Мэдэх хэрэгтэй зүйлс

Энэ бол **туршилтын хувилбар**. Одоогоор нэг утас (vivo X50), нэг хүний дуугаар л шалгасан.

- Утас ойрхон, өрөө чимээгүй үед хамгийн сайн ажиллана. Утас холдох, чимээ ихсэх тусам хоцорч, алдаа нь нэмэгдэнэ.
- Хуучин, удаан утсан дээр текст хоцорч магадгүй. Тэр үед «Тогтмол хурдаар» горимыг ашиглаарай.
- Таны утсан дээр хэр ажиллаж байгааг [энд бичээрэй](https://github.com/Kizaialt/daguul/issues/new/choose). Сайн ажилласан ч хэлээрэй, бидэнд их тус болно.

## Нууцлал

Таны дуу, скрипт утаснаас тань гарахгүй. Дуу танилт бүхэлдээ утсан дотор ажиллана. Дэлгэрэнгүйг [PRIVACY.md](PRIVACY.md)-ээс уншаарай.

---

## English

**A free teleprompter for Android that follows your voice in Mongolian.**

Put the phone next to your camera and read. The text moves with your voice, waits while you improvise, and catches up when
you return to the script. No internet, no account, no ads.

- **Follows loosely.** Change, skip or add words. It looks up to 15 words ahead and holds still when you leave the script.
- **Hands-free.** The next scene comes up by itself when one ends.
- **Write on your PC.** The phone serves a small page on your own Wi-Fi: paste, drop a `.docx` or `.txt`, send.
- **Mirroring** for glass prompters, plus steady-speed and manual scrolling.
- The interface is in Mongolian, with English in Settings (Тохиргоо → Хэл).

**Install:** download the `.apk` (about 67 MB) from [Releases](https://github.com/Kizaialt/daguul/releases/latest). It needs Android 10
or later on a 64-bit ARM phone. There is no iPhone version.

**This is a beta, tested on one phone (vivo X50) with one voice.** It works best close to the phone in a quiet room; with
distance and noise it lags and makes more mistakes. Reports from other phones and voices are the most useful help:
[tell us how it went](https://github.com/Kizaialt/daguul/issues/new/choose).

### Build it yourself

You need JDK 17, Python 3, and the Android SDK with NDK 27.2.12479018 and CMake 3.22.1 (Android Studio can install them).

```
git clone --recurse-submodules https://github.com/Kizaialt/daguul.git
cd daguul
python tools/get_voice_model.py
cd android
./gradlew :core:test :app:assembleRelease
```

Set `ANDROID_HOME`, or open `android/` once in Android Studio. The APK lands in `android/app/build/outputs/apk/release/`.
Without your own `keystore/` it is signed with your debug key, so it cannot update a copy installed from Releases.
Always test voice-follow with the release build: debug native code is about ten times slower.

How it works and what was measured: [docs/how-it-works.md](docs/how-it-works.md). Contributing: [CONTRIBUTING.md](CONTRIBUTING.md).

### Thanks

The Mongolian speech model is [whisper-tiny-mn-9](https://huggingface.co/bayartsogt/whisper-tiny-mn-9) by **Bayartsogt
Yadamsuren**, which makes this app possible. It runs on [whisper.cpp](https://github.com/ggml-org/whisper.cpp), with
[Silero VAD](https://github.com/snakers4/silero-vad), [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) and
[Noto Sans](https://notofonts.github.io). Their licences are in
[NOTICES.txt](android/app/src/main/assets/NOTICES.txt) and inside the app.

The app's own code is under the [MIT licence](LICENSE).

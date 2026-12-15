# Хувь нэмэр оруулах · Contributing

**Код бичдэггүй ч тусалж болно.** Апп таны утас, таны дуугаар хэр ажиллаж байгааг
[бичээрэй](https://github.com/Kizaialt/daguul/issues/new/choose). Монгол орчуулга эвгүй сонсогдвол бас хэлээрэй.

## The most useful help

1. **Reports from other phones and voices**, good or bad: phone model, distance, room, what the text did.
2. **Mongolian wording**: `android/app/src/main/res/values-mn/strings.xml`, and the `TEXT` table in
   `android/app/src/main/assets/editor/index.html`.
3. **Following at a distance and in noise.** Read [docs/how-it-works.md](docs/how-it-works.md) first.

Please do not attach recordings of other people, or scripts you would not want public.

## Code

| Where | What |
|---|---|
| `android/core` | Script parsing, matching, scrolling speed. Pure Kotlin with tests, no Android. All following logic lives here |
| `android/app` | Screens, microphone, the page for the PC |
| `android/app/src/main/cpp/engine.h` | Speech recognition settings, shared with the simulator |
| `android/eval`, `tools/live_engine` | Simulator: plays recordings through the app's own code on a PC |
| `tools/phone.py` | Scripts to and from the phone, from the command line |

- Run `./gradlew :core:test` in `android/`. A change to the following logic needs a test in `MatcherTest` or `FollowerTest`.
- Measure changes to recognition or matching with the simulator, and put the numbers in the pull request.
- New text in the app goes into both `values/strings.xml` and `values-mn/strings.xml`.
- Contributions are under the MIT licence.

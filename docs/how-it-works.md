# How it works

```
microphone -> voice detector -> last 3 seconds, transcribed again and again -> matcher -> gliding text
```

**Recognition.** While someone speaks, the newest 3 seconds go through a tiny Whisper model fine-tuned for Mongolian
(`whisper-tiny-mn-9`, 8-bit, 44 MB), back to back, about twice a second. Each pass leans toward the words the script expects
next (`engine.h`), which helps most when the phone is far away.

**Matching** (`AnchorMatcher`). The recognised words are lined up with the script around the current position: at most 15
words ahead and about one sentence back. Distinctive words count for more than everyday ones, and several words in the right
order count together. With too little evidence the text holds still, which is what happens when you improvise.

**Moving** (`Follower`). Recognition is always a little late, so between passes the text glides on at your own reading
speed, at most 2.5 words past what was surely understood. It stops when you stop.

**Speed.** The app ships one speech library per processor generation and loads the best one the phone supports.

## What was measured

One reader, three clips (43 s, 13 sentences), played through the app's own code on a PC with the phone's timing. "Mid" and
"far" are simulated with room echo and noise 18 and 10 dB below the voice. **This is a small sample: one voice, close
recordings, hardly any real improvising.**

| | Close | Mid | Far |
|---|---|---|---|
| Words the text is late, on average | 0.3 | 1.6 | 2.0 |
| Time spent more than 2 words late | 5 % | 28 % | 43 % |
| Sentences followed | 13 of 13 | 13 of 13 | 12 of 13 |

- Reading unrelated speech, the text moved wrongly about 1.1 times a minute.
- One pass takes about 0.3 to 0.55 s on a Snapdragon 765G. Its encoder part takes about 0.23 s there, and about 0.41 s with
  the library that older phones (ARMv8.0) get, measured on the same phone.

## What we learned

- **Encoder length.** Whisper can be told to look at less than 30 s of audio. At just the 3 s we use (length 158) the model
  repeated itself in 35 of 40 tests; at 400 in 2 of 40.
- **Shorter windows** (2 to 2.5 s) are quicker but lose the voice at a distance.
- **A strict voice detector** was the main cause of jerky text at a distance: it kept deciding the reader had stopped.
- **Predicting too far is worse than being late.** With a limit of 5 words and 0.8 s of lead the text jumped ahead of the
  reader. Now it is 2.5 words and 0.2 s.
- **More threads are not faster.** Slow cores hold up the fast ones, so the app uses as many threads as there are fast
  cores (2 to 4).

## Run the simulator

Build `tools/live_engine` with CMake and the tool with `./gradlew :eval:installDist`. You need recordings of someone reading a
script, and the script as text. `NAME:SCENE` says which scene (counted from 0) a recording reads.

Each recording also needs the time every word was said, in `runs/truth/NAME.json`. Make it with any good speech recogniser
that gives word times, and check it by ear: `{"words": [{"w": "Сайн", "s": 2.03, "e": 2.63}, …]}` (start and end in seconds).

```
pip install numpy soundfile faster-whisper
python tools/prepare_sim.py a=first.wav b=second.wav
android/eval/build/install/eval/bin/eval live --script script.txt --runs runs --takes a:0,b:1 \
    --exe PATH/live_engine --model models/phone-assets/models/voice.bin --lean 2.5/1.5
```

## Make the voice model yourself

`voice.bin` is the original model in another file format, with its weights rounded to 8 bits:

```
git clone https://huggingface.co/bayartsogt/whisper-tiny-mn-9
git clone https://github.com/openai/whisper openai-whisper
python third_party/whisper.cpp/models/convert-h5-to-ggml.py whisper-tiny-mn-9 openai-whisper .
whisper-quantize ggml-model.bin voice.bin q8_0
```

The converter needs `vocab.json` and `added_tokens.json`. If the model's folder lacks them, take them from `openai/whisper-tiny`,
which has the same vocabulary. `whisper-quantize` comes from building whisper.cpp.

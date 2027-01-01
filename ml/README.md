# Recognition of the counter

Two small networks work together. Both only learn from drawn images, so no photos with unclear licenses are involved.

| Script | Weights in `app/src/main/res/raw/` | Task |
| --- | --- | --- |
| `locator.py` | `locator.bin` | Marks the center of every digit in a photo. `CounterFinder.kt` looks for a row of equally spaced marks |
| `train.py` | `digits.bin` | Reads the digit in one box |

```bash
uv venv venv
uv pip install --python venv/bin/python torch --index-url https://download.pytorch.org/whl/cpu
uv pip install --python venv/bin/python numpy pillow
mkdir out
venv/bin/python train.py out 600 6 9                # folder, seconds, seed, threads
venv/bin/python locator.py out 840 2 7 40000        # folder, seconds, seed, threads, drawn scenes
cp out/digits_6.bin ../app/src/main/res/raw/digits.bin
cp out/locator.bin ../app/src/main/res/raw/locator.bin
```

With a folder of real digit images as the fifth argument (the first letter of each file name is the digit), `train.py` also
prints the accuracy. Such images are only used for measuring. `PhotoMeasureTest` measures both networks on whole photos, its
folder is set with `TEST_PHOTOS`.

The layers in the scripts and in `DigitNet.kt` and `CounterFinder.kt` must match. `RecognitionTest` runs the exported weights
on drawn counters.

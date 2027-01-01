"""Trains the network that finds the counter in a photo, on drawn meters only, and exports the weights.

usage: locator.py OUT_DIR SECONDS SEED THREADS SCENES
The network marks the center of every digit that is about 16 to 27 pixels high. The app runs it on the photo in
several sizes and looks for a row of equally spaced marks.
"""

import math
import multiprocessing as mp
import random
import string
import sys
import time

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFilter, ImageFont
from torch import nn

from train import SEGMENTS, font_files

W, H = 224, 128
STRIDE = 4
LOW, HIGH = 16, 27  # height of the digits the network reacts to
OVER = 2  # scenes are drawn larger and scaled down
FONTS = font_files()


def font(size, cache={}):  # noqa: B006
    key = (random.choice(FONTS), max(6, int(size)))
    if key not in cache:
        cache[key] = ImageFont.truetype(*key)
    return cache[key]


def draw_digit(d, x, y, h, width, fill, style):
    """Draws a digit with the ink height h, centered at x, y. Returns an image mask."""
    if style == "segments":
        m = Image.new("L", (int(h), int(h * 1.3)))
        dr = ImageDraw.Draw(m)
        t = max(1, int(h * style_t))
        a, b, c0, c1, c2 = h * 0.2, h * 0.75, h * 0.1, h * 0.6, h * 1.1
        lines = {
            "a": (a, c0, b, c0),
            "b": (b, c0, b, c1),
            "c": (b, c1, b, c2),
            "d": (a, c2, b, c2),
            "e": (a, c1, a, c2),
            "f": (a, c0, a, c1),
            "g": (a, c1, b, c1),
        }
        for s in SEGMENTS[int(d)]:
            dr.line(lines[s], fill=255, width=t)
        return m
    f = font(h * 1.38)
    box = f.getbbox(d)
    m = Image.new("L", (max(1, box[2] - box[0]), max(1, box[3] - box[1])))
    ImageDraw.Draw(m).text((-box[0], -box[1]), d, font=f, fill=255)
    return m.resize((max(2, int(m.width * h / m.height * width)), max(2, int(h))), Image.BILINEAR)


style_t = 0.12


def scene(seed):
    """One drawn piece of a meter with the positions of its digits."""
    random.seed(seed)
    rnd = random.random
    w, h = W * OVER, H * OVER
    plate = random.choice(
        [random.randint(150, 250), random.randint(150, 250), random.randint(20, 90), random.randint(90, 160)]
    )
    im = Image.new("L", (w, h), plate)
    dr = ImageDraw.Draw(im)
    dark = lambda: max(0, plate - random.randint(60, 200)) if plate > 110 else min(255, plate + random.randint(60, 200))
    # Lines, boxes, barcodes, screws and labels of the meter
    for _ in range(random.randint(0, 5)):
        x, y = rnd() * w, rnd() * h
        kind = random.choice("lrrebb")
        if kind == "l":
            dr.line(
                (x, y, x + rnd() * w, y + random.choice([0, 0, rnd() * 20])), fill=dark(), width=random.randint(1, 8)
            )
        elif kind == "r":
            dr.rectangle(
                (x, y, x + rnd() * 200, y + rnd() * 80),
                outline=dark(),
                width=random.randint(1, 8),
                fill=random.choice([None, dark()]),
            )
        elif kind == "e":
            r = rnd() * 40 + 4
            dr.ellipse(
                (x, y, x + r, y + r), outline=dark(), width=random.randint(1, 5), fill=random.choice([None, dark()])
            )
        else:
            xx, c = x, dark()
            while xx < x + 150:
                b = random.randint(1, 6)
                dr.rectangle((xx, y, xx + b, y + random.randint(28, 32)), fill=c)
                xx += b + random.randint(1, 6)
    for _ in range(random.randint(0, 6)):
        letters = string.ascii_uppercase if rnd() < 0.4 else string.ascii_lowercase
        text = "".join(random.choice(letters + " ") for _ in range(random.randint(2, 14)))
        text = random.choice([text, text, "kWh", "m³", "Drehstromzähler", "Wechselstromzähler", "V Hz A", "Type", "CE"])
        dr.text((rnd() * w - 30, rnd() * h), text, font=font(rnd() * 45 + 12), fill=dark())
    points = []
    if rnd() < 0.85:
        # The counter: sometimes too small or too large for this size of the image
        size = (
            random.uniform(LOW, HIGH)
            if rnd() < 0.72
            else random.choice([random.uniform(8, 13), random.uniform(33, 60)])
        )
        ink = size * OVER
        n = random.randint(4, 9)
        segments = rnd() < 0.2
        pitch = ink * (random.uniform(0.66, 0.95) if segments else random.uniform(0.62, 1.4))
        x0 = w / 2 - pitch * (n - 1) / 2 + random.uniform(-0.35, 0.35) * w
        cy = h / 2 + random.uniform(-0.38, 0.38) * h
        single = rnd() < 0.4  # one window per digit or one for all
        margin_y = ink * random.uniform(0.04, 0.35)
        shift = random.uniform(-0.8, 0.8) * margin_y
        inv = rnd() < 0.72
        back = random.randint(5, 90) if inv else random.randint(150, 250)
        if segments:
            back = min(255, max(0, plate + random.randint(-30, 30)))
            inv = back < 110
        fore = random.randint(max(back + 70, 150), 255) if inv else random.randint(0, max(0, min(100, back - 70)))
        top, bottom = cy - ink / 2 - margin_y + shift, cy + ink / 2 + margin_y + shift
        left, right = x0 - pitch / 2, x0 + pitch * (n - 0.5)
        border = rnd() * 14
        if rnd() < 0.6:
            b = rnd() * 16
            dr.rectangle((left - border - b, top - border - b, right + border + b, bottom + border + b), fill=dark())
            dr.rectangle((left - border, top - border, right + border, bottom + border), fill=random.randint(0, 255))
        if not single:
            dr.rectangle((left, top, right, bottom), fill=back)
        f_state = random.getstate()
        width = random.uniform(0.75, 1.25)
        gap = pitch * random.uniform(0.03, 0.13)
        red = random.randint(0, 2)
        for i in range(n):
            x = x0 + i * pitch
            bb = back if i < n - red else min(255, max(0, back + (random.randint(20, 60) if inv else -40)))
            box = (
                int(x - pitch / 2 + (gap if single else 0)),
                int(top),
                int(x + pitch / 2 - (gap if single else 0)),
                int(bottom),
            )
            if box[2] <= box[0] or box[3] <= box[1]:
                continue
            win = Image.new("L", (box[2] - box[0], box[3] - box[1]), bb)
            turn = 0 if segments or rnd() < 0.8 else random.uniform(-0.5, 0.5)
            d = random.randint(0, 9)
            state = random.getstate()
            for k in (-1, 0, 1):
                random.setstate(f_state)  # the same font for the whole counter
                m = draw_digit(str((d + k) % 10), 0, 0, ink, width, fore, "segments" if segments else "font")
                yy = cy - box[1] + (k - turn) * ink * 1.5
                if segments and k:
                    continue
                win.paste(fore, (int(win.width / 2 - m.width / 2), int(yy - m.height / 2)), m)
            random.setstate(state)
            im.paste(win, box[:2])
            if LOW * 0.9 <= size <= HIGH * 1.1:
                points.append((x / OVER, cy / OVER))
        # Reflections on the wheels: a light band that crosses all digits, strongest on the paint
        if rnd() < 0.35 and not segments:
            a = np.asarray(im, dtype=np.float32)
            yy = np.arange(h)[:, None]
            band = np.exp(-(((yy - cy - random.uniform(-0.4, 0.4) * ink) / (ink * random.uniform(0.05, 0.2))) ** 2))
            part = np.zeros_like(a)
            part[max(0, int(top)) : max(0, int(bottom)), max(0, int(left)) : max(0, int(right))] = 1
            a = a + band * part * (20 + 0.6 * a) * random.uniform(0.3, 1.2)
            im = Image.fromarray(a.clip(0, 255).astype(np.uint8))
    # Tilt, size, light, blur and noise
    angle = random.gauss(0, 2.5)
    im = im.rotate(angle, Image.BILINEAR, fillcolor=plate)
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    points = [
        ((x - W / 2) * c + (y - H / 2) * s + W / 2, -(x - W / 2) * s + (y - H / 2) * c + H / 2) for x, y in points
    ]
    im = im.filter(ImageFilter.GaussianBlur(random.choice([0.5, 1, 1.5, 2, 3]))).resize((W, H), Image.BILINEAR)
    a = np.asarray(im, dtype=np.float32) / 255
    yy, xx = np.mgrid[-1 : 1 : H * 1j, -1 : 1 : W * 1j]
    a = a * (1 + random.uniform(-0.4, 0.4) * xx + random.uniform(-0.4, 0.4) * yy)
    if rnd() < 0.3:
        a = a + random.uniform(0.1, 0.7) * np.exp(
            -((xx - random.uniform(-1, 1)) ** 2 + (yy - random.uniform(-1, 1)) ** 2) / random.uniform(0.02, 0.3)
        )
    a = a * random.uniform(0.5, 1) + np.random.default_rng(seed).normal(0, random.uniform(0.002, 0.05), a.shape)
    target = np.zeros((H // STRIDE, W // STRIDE), dtype=np.uint8)
    for x, y in points:
        i, j = int(y / STRIDE), int(x / STRIDE)
        if 0 <= i < target.shape[0] and 0 <= j < target.shape[1]:
            target[max(0, i - 1) : i + 2, max(0, j - 1) : j + 2] = np.maximum(
                target[max(0, i - 1) : i + 2, max(0, j - 1) : j + 2], 1
            )
            target[i, j] = 2
    return (a.clip(0, 1) * 255).astype(np.uint8), target


def contrast(x):
    """Brightness compared with the surroundings of 33 x 33 pixels, as in CounterFinder.kt."""

    def mean_of(v):
        v = F.avg_pool2d(v, (33, 1), 1, (16, 0), count_include_pad=False)
        return F.avg_pool2d(v, (1, 33), 1, (0, 16), count_include_pad=False)

    mean = mean_of(x)
    square = mean_of(x * x)
    return (x - mean) / ((square - mean * mean).clamp(min=0).sqrt() + 0.04)


def net():
    def block(a, b, d=1):
        return [nn.Conv2d(a, b, 3, padding=d, dilation=d), nn.BatchNorm2d(b), nn.ReLU()]

    return nn.Sequential(
        *block(1, 12), nn.MaxPool2d(2), *block(12, 24), nn.MaxPool2d(2), *block(24, 32), *block(32, 32, 2), nn.Conv2d(32, 1, 1)
    )  # fmt: skip


def export(model, path):
    out, m = [], list(model)
    for i, layer in enumerate(m):
        if isinstance(layer, nn.Conv2d):
            if i + 1 < len(m):
                bn = m[i + 1]
                s = bn.weight / torch.sqrt(bn.running_var + bn.eps)
                out += [layer.weight * s[:, None, None, None], (layer.bias - bn.running_mean) * s + bn.bias]
            else:
                out += [layer.weight, layer.bias]
    np.concatenate([t.detach().numpy().ravel() for t in out]).astype("<f2").tofile(path)


def main():
    out, seconds, seed, threads, count = (
        sys.argv[1],
        float(sys.argv[2]),
        int(sys.argv[3]),
        int(sys.argv[4]),
        int(sys.argv[5]),
    )
    start = time.time()
    with mp.Pool(threads) as pool:
        data = pool.map(scene, range(seed * 10**7, seed * 10**7 + count), chunksize=64)
    print(f"{count} scenes in {time.time() - start:.0f}s", flush=True)
    sheet = Image.new("L", (W * 6, H * 6))
    for k, (a, t) in enumerate(data[:36]):
        a = a.copy()
        a[::1][np.kron(t == 2, np.pad(np.ones((2, 2), bool), 1))] = 255
        sheet.paste(Image.fromarray(a), (k % 6 * W, k // 6 * H))
    sheet.save(out + "/scenes.png")
    if seconds == 0:
        return
    torch.set_num_threads(threads)
    torch.manual_seed(seed)
    # Once for all scenes, it takes longer than a training step
    raw = torch.cat(
        [
            contrast(torch.tensor(np.stack([a for a, _ in data[i : i + 200]]))[:, None].float() / 255).half()
            for i in range(0, count, 200)
        ]
    )
    y = torch.tensor(np.stack([t for _, t in data]))[:, None]
    model = net().to(memory_format=torch.channels_last)  # a third faster
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-3)
    average = torch.optim.swa_utils.AveragedModel(
        model, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(0.995), use_buffers=True
    )
    start, step, held = time.time(), 0, 400
    while (t := time.time() - start) < seconds:
        for group in opt.param_groups:
            group["lr"] = 3e-3 * 0.5 * (1 + math.cos(math.pi * t / seconds)) + 1e-5
        i = torch.randint(held, len(raw), (32,))
        p = model(raw[i].float().to(memory_format=torch.channels_last))
        target = y[i]
        # The cells next to a center count as neither right nor wrong
        loss = F.binary_cross_entropy_with_logits(
            p, (target == 2).float(), weight=torch.where(target == 1, 0.0, torch.where(target == 2, 12.0, 1.0))
        )
        opt.zero_grad()
        loss.backward()
        opt.step()
        average.update_parameters(model)
        step += 1
        if step % 200 == 0:
            print(f"{t:.0f}s step {step} loss {loss.item():.4f}", flush=True)
    model = average.module.eval()
    with torch.no_grad():
        p = model(raw[:held].float()).sigmoid()
    t = y[:held]
    print(
        "digits found",
        ((p > 0.5) & (t == 2)).sum().item() / (t == 2).sum().item(),
        "false marks per scene",
        ((p > 0.5) & (t == 0)).sum().item() / held,
    )
    export(model, out + "/locator.bin")
    torch.save(model.state_dict(), out + "/locator.pt")


if __name__ == "__main__":
    main()

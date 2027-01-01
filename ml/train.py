"""Trains the digit network of the app on synthetic digits only and exports the weights.

usage: train.py OUT_DIR SECONDS SEED THREADS [EVAL_DIR]
EVAL_DIR: optional folder with real digit images (first letter of the file name = digit). Only used for measuring.
"""

import glob
import math
import os
import random
import subprocess
import sys
import time

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFont
from torch import nn

W, H = 20, 32  # input of the network
GW, GH = 48, 72  # glyph cell on the wheel
FAMILIES = [
    "Liberation Sans",
    "Liberation Sans Narrow",
    "Nimbus Sans",
    "Nimbus Sans Narrow",
    "FreeSans",
    "DejaVu Sans",
    "Ubuntu",
    "Ubuntu Sans",
    "Noto Sans",
    "Noto Sans Display",
    "URW Gothic",
    "Noto Sans Mono",
    "DejaVu Sans Mono",
    "Liberation Mono",
    "Ubuntu Mono",
    "Ubuntu Sans Mono",
    "Noto Sans CJK JP",
]
SEGMENTS = ["abcdef", "bc", "abged", "abgcd", "fgbc", "afgcd", "afgedc", "abc", "abcdefg", "abcdfg"]


def font_files():
    out = subprocess.run(
        ["fc-list", "--format", "%{file}|%{family[0]}|%{style[0]}\n"], capture_output=True, text=True, check=True
    )
    rows = [line.split("|") for line in out.stdout.splitlines()]
    return sorted(f for f, fam, style in rows if fam in FAMILIES and "Thin" not in style and "ExtraLight" not in style)


def fit(mask, height, width):
    """Crops the ink and centers it in a cell, scaled to the given height and at most the given width."""
    box = mask.getbbox()
    m = mask.crop(box)
    s = height / m.height
    w = max(3, min(width, round(m.width * s)))
    m = m.resize((w, height), Image.LANCZOS)
    cell = Image.new("L", (GW, GH))
    cell.paste(m, ((GW - w) // 2, (GH - height) // 2))
    return np.asarray(cell, dtype=np.float32) / 255


def segment_digit(d, t, slant):
    im = Image.new("L", (120, 160))
    dr = ImageDraw.Draw(im)
    x0, x1, y0, ym, y1, g = 30, 90, 20, 80, 140, 3
    lines = {
        "a": (x0 + g, y0, x1 - g, y0),
        "b": (x1, y0 + g, x1, ym - g),
        "c": (x1, ym + g, x1, y1 - g),
        "d": (x0 + g, y1, x1 - g, y1),
        "e": (x0, ym + g, x0, y1 - g),
        "f": (x0, y0 + g, x0, ym - g),
        "g": (x0 + g, ym, x1 - g, ym),
    }
    for s in SEGMENTS[d]:
        dr.line(lines[s], fill=255, width=t)
    return im.transform(im.size, Image.AFFINE, (1, slant, -slant * 80, 0, 1, 0), Image.BILINEAR)


def glyphs():
    """Returns a tensor [styles, 10, GH, GW] and the number of wheel fonts (the rest are segment displays)."""
    styles = []
    for path in font_files():
        try:
            font = ImageFont.truetype(path, 90)
        except OSError:
            continue
        for narrow in (30, 38):
            row = []
            for d in range(10):
                im = Image.new("L", (160, 160))
                ImageDraw.Draw(im).text((40, 20), str(d), font=font, fill=255)
                row.append(fit(im, 52, 14 if d == 1 and narrow == 30 else narrow))
            styles.append(np.stack(row))
    wheels = len(styles)
    for t in (9, 13, 17, 21):
        for slant in (0, 0.08, 0.15):
            row = []
            for d in range(10):
                # Keep the position of the 1 on the right side: do not crop to the ink
                m = segment_digit(d, t, slant).resize((GW + 6, GH), Image.LANCZOS).crop((3, 0, 3 + GW, GH))
                row.append(np.asarray(m, dtype=np.float32) / 255)
            styles.append(np.stack(row))
    return torch.tensor(np.stack(styles)), wheels


def u(n, a, b):
    return torch.rand(n) * (b - a) + a


def batch(g, wheels, n):
    lcd = torch.rand(n) < 0.22
    style = torch.where(lcd, torch.randint(wheels, len(g), (n,)), torch.randint(0, wheels, (n,)))
    d = torch.randint(0, 10, (n,))
    # Position of the wheel: mostly at rest, sometimes between two digits
    off = torch.where(torch.rand(n) < 0.7, torch.randn(n) * 0.04, u(n, -0.5, 0.5)).clamp(-0.5, 0.5)
    off[lcd] = 0
    strip = torch.cat([g[style, (d - 1) % 10], g[style, d], g[style, (d + 1) % 10]], 1)
    strip[lcd, :GH] = 0
    strip[lcd, 2 * GH :] = 0
    # Affine from the output cell to the strip (normalized coordinates, the strip is 3 cells high)
    sy, sx = u(n, 0.74, 1.12), u(n, 0.72, 1.3)
    rot, shear = torch.randn(n) * 0.045, torch.randn(n) * 0.06
    tx, ty = torch.randn(n).clamp(-2, 2) * 0.1, torch.randn(n).clamp(-2, 2) * 0.1
    # Boxes that do not fit: beside the digit, too small, too large or without any digit. They have no answer.
    kind = torch.where(torch.rand(n) < 0.2, torch.randint(1, 5, (n,)), 0)
    tx = torch.where(kind == 1, u(n, 0.75, 1.3) * torch.randn(n).sign(), tx)
    sy, sx = torch.where(kind == 2, sy * 0.5, sy), torch.where(kind == 2, sx * 0.5, sx)
    sy, sx = torch.where(kind == 3, sy * 2, sy), torch.where(kind == 3, sx * 2, sx)
    th = torch.zeros(n, 2, 3)
    th[:, 0, 0], th[:, 0, 1], th[:, 0, 2] = sx, shear + rot * 1.5, tx
    th[:, 1, 0], th[:, 1, 1], th[:, 1, 2] = -rot * 0.67 / 3, sy / 3, (2 * off + ty) / 3
    big = F.affine_grid(th, (n, 1, H * 2, W * 2), align_corners=False)
    ink = F.grid_sample(strip[:, None], big, align_corners=False)
    ink[kind == 4] = 0
    bg, fg = u(n, 0, 0.45), u(n, 0.5, 1)
    swap = torch.rand(n) < 0.45
    bg, fg = torch.where(swap, fg, bg)[:, None, None, None], torch.where(swap, bg, fg)[:, None, None, None]
    x = bg + (fg - bg) * ink
    yy, xx = torch.meshgrid(torch.linspace(-1, 1, H * 2), torch.linspace(-1, 1, W * 2), indexing="ij")
    # Uneven light, the curvature of the wheel, a glare spot and the frame of the window
    x = x * (1 + u(n, -0.3, 0.3)[:, None, None, None] * xx + u(n, -0.3, 0.3)[:, None, None, None] * yy)
    x = x * (1 - u(n, 0, 0.5)[:, None, None, None] * yy.abs() ** 3)
    spot = torch.exp(
        -((xx - u(n, -1, 1)[:, None, None]) ** 2 + (yy - u(n, -1, 1)[:, None, None]) ** 2)
        / u(n, 0.03, 0.4)[:, None, None]
    )
    x = x + (spot * (torch.rand(n) < 0.2)[:, None, None] * u(n, 0.1, 0.6)[:, None, None])[:, None]
    for coord, lo in ((xx, 0.72), (yy, 0.78)):
        for sign in (1, -1):
            edge = (coord * sign)[None] > u(n, lo, 1.0)[:, None, None]
            on = (torch.rand(n) < 0.4)[:, None, None]
            x = torch.where((edge & on)[:, None], u(n, 0, 1)[:, None, None, None].expand_as(x), x)
    # A light band across the digit, strongest on the white paint
    band = torch.exp(-(((yy - u(n, -0.7, 0.5)[:, None, None]) / u(n, 0.06, 0.3)[:, None, None]) ** 2))[:, None]
    on = (torch.rand(n) < 0.25)[:, None, None, None]
    x = x + band * on * (0.1 + 0.7 * x) * u(n, 0.2, 1.1)[:, None, None, None]
    # The window often ends right at the digit
    low = (yy[None] > u(n, 0.58, 0.85)[:, None, None])[:, None] & (torch.rand(n) < 0.15)[:, None, None, None]
    x = torch.where(low, u(n, 0, 1)[:, None, None, None].expand_as(x), x)
    # Scale next to the last wheel
    ticks = ((xx[None] > u(n, 0.5, 0.85)[:, None, None]) & (torch.sin(yy[None] * u(n, 15, 45)[:, None, None]) > 0.3))[
        :, None
    ]
    x = torch.where(ticks & (torch.rand(n) < 0.12)[:, None, None, None], fg.expand_as(x), x)
    # Resolution of the photo, blur, noise
    k = random.choice([0, 1, 1, 2, 3, 5])
    for _ in range(k):
        x = F.avg_pool2d(F.pad(x, (1, 1, 1, 1), mode="replicate"), 3, 1)
    x = F.avg_pool2d(x, 2)
    if random.random() < 0.25:
        x = F.interpolate(
            F.interpolate(x, scale_factor=random.uniform(0.45, 0.8), mode="bilinear"), (H, W), mode="bilinear"
        )
    x = x + torch.randn_like(x) * u(n, 0, 0.07)[:, None, None, None]
    y = torch.zeros(n, 10)
    a = off.abs()
    part = ((a - 0.25) / 0.5).clamp(0, 0.5)  # only clearly turned wheels are ambiguous
    other = (d + off.sign().long()) % 10
    y[torch.arange(n), d] = 1 - part
    y[torch.arange(n), other] += part
    y[kind > 0] = 0.1
    return normalize(x.clamp(0, 1)), y


def normalize(x):
    return (x - x.mean((2, 3), keepdim=True)) / (x.std((2, 3), keepdim=True, unbiased=False) + 0.02)


def net():
    def block(a, b):
        return [nn.Conv2d(a, b, 3, padding=1), nn.BatchNorm2d(b), nn.ReLU()]

    return nn.Sequential(
        *block(1, 16), nn.MaxPool2d(2), *block(16, 32), nn.MaxPool2d(2), *block(32, 48), nn.MaxPool2d(2),
        nn.Flatten(), nn.Dropout(0.2), nn.Linear(48 * 4 * 2, 64), nn.ReLU(), nn.Linear(64, 10),
    )  # fmt: skip


def load_real(folder):
    xs, ys = [], []
    for f in sorted(glob.glob(folder + "/*.jpg")):
        c = os.path.basename(f)[0]
        if c.isdigit():
            xs.append(np.asarray(Image.open(f).convert("L").resize((W, H), Image.BILINEAR), dtype=np.float32) / 255)
            ys.append(int(c))
    return normalize(torch.tensor(np.stack(xs))[:, None]), torch.tensor(ys)


def export(model, path):
    """Folds the batch norm into the convolutions and writes all values as float16, little endian."""
    out = []
    m = list(model)
    for i, layer in enumerate(m):
        if isinstance(layer, nn.Conv2d):
            bn = m[i + 1]
            s = bn.weight / torch.sqrt(bn.running_var + bn.eps)
            out += [layer.weight * s[:, None, None, None], (layer.bias - bn.running_mean) * s + bn.bias]
        elif isinstance(layer, nn.Linear):
            out += [layer.weight, layer.bias]
    np.concatenate([t.detach().numpy().ravel() for t in out]).astype("<f2").tofile(path)


def main():
    out, seconds, seed, threads = sys.argv[1], float(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
    torch.set_num_threads(threads)
    torch.manual_seed(seed)
    random.seed(seed)
    g, wheels = glyphs()
    print("styles", len(g), "wheels", wheels, flush=True)
    b, y = batch(g, wheels, 240)
    sheet = (
        (b[:, 0] * 50 + 128)
        .clamp(0, 255)
        .byte()
        .numpy()
        .reshape(8, 30, H, W)
        .transpose(0, 2, 1, 3)
        .reshape(8 * H, 30 * W)
    )
    Image.fromarray(sheet).resize((30 * W * 2, 8 * H * 2)).save(out + "/synth.png")
    if seconds == 0:
        return
    model = net()
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-3)
    average = torch.optim.swa_utils.AveragedModel(
        model, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(0.998), use_buffers=True
    )
    start, step = time.time(), 0
    while (t := time.time() - start) < seconds:
        for group in opt.param_groups:
            group["lr"] = 3e-3 * 0.5 * (1 + math.cos(math.pi * t / seconds)) + 1e-5
        x, y = batch(g, wheels, 256)
        loss = F.cross_entropy(model(x), y)
        opt.zero_grad()
        loss.backward()
        opt.step()
        average.update_parameters(model)
        step += 1
        if step % 500 == 0:
            print(f"{t:.0f}s step {step} loss {loss.item():.3f}", flush=True)
    model = average.module
    model.eval()
    export(model, f"{out}/digits_{seed}.bin")
    torch.save(model.state_dict(), f"{out}/digits_{seed}.pt")
    if len(sys.argv) > 5:
        x, y = load_real(sys.argv[5])
        with torch.no_grad():
            p = model(x).softmax(1)
        ok = p.argmax(1) == y
        print("real images", len(y), "accuracy", round(ok.float().mean().item(), 4))
        print("per digit", [round(ok[y == d].float().mean().item(), 3) for d in range(10)])
        top2 = (p.topk(2).indices == y[:, None]).any(1)
        sure = p.max(1).values > 0.9
        print(
            "top2",
            round(top2.float().mean().item(), 4),
            "sure",
            round(sure.float().mean().item(), 3),
            "acc if sure",
            round(ok[sure].float().mean().item(), 4),
        )


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""纯标准库生成图标：启动图标（各密度）与通知小图标（各密度）。
不依赖 Pillow，直接写 PNG（zlib + struct）。"""

import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")

MIPMAPS = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
DRAWABLES = {"mdpi": 24, "hdpi": 36, "xhdpi": 48, "xxhdpi": 72, "xxxhdpi": 96}


def write_png(path, w, h, buf):
    raw = b"".join(b"\x00" + bytes(buf[y * w * 4:(y + 1) * w * 4]) for y in range(h))

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(png)


def canvas(w, h):
    return bytearray(w * h * 4)


def blend(buf, w, h, x, y, r, g, b, a):
    if x < 0 or y < 0 or x >= w or y >= h or a <= 0:
        return
    i = (y * w + x) * 4
    sa = a / 255.0
    da = buf[i + 3] / 255.0
    oa = sa + da * (1 - sa)
    if oa <= 0:
        return
    for k, v in enumerate((r, g, b)):
        buf[i + k] = int((v * sa + buf[i + k] * da * (1 - sa)) / oa)
    buf[i + 3] = int(oa * 255)


def fill_round_rect(buf, w, h, x0, y0, x1, y1, rad, color, top_color=None):
    """带圆角的矩形；top_color 给定时做纵向渐变。"""
    for y in range(int(y0), int(y1)):
        for x in range(int(x0), int(x1)):
            dx = max(x0 + rad - x, 0, x - (x1 - rad))
            dy = max(y0 + rad - y, 0, y - (y1 - rad))
            if dx * dx + dy * dy > rad * rad:
                continue
            if top_color is None:
                c = color
            else:
                t = (y - y0) / max(1.0, (y1 - y0))
                c = tuple(int(color[i] + (top_color[i] - color[i]) * t) for i in range(3))
            blend(buf, w, h, x, y, c[0], c[1], c[2], color[3] if len(color) > 3 else 255)


def draw_line(buf, w, h, x0, y0, x1, y1, width, color):
    steps = int(max(abs(x1 - x0), abs(y1 - y0)) * 2) + 1
    half = width / 2.0
    for i in range(steps + 1):
        t = i / steps
        cx = x0 + (x1 - x0) * t
        cy = y0 + (y1 - y0) * t
        for dy in range(int(-half) - 1, int(half) + 2):
            for dx in range(int(-half) - 1, int(half) + 2):
                if dx * dx + dy * dy <= half * half:
                    blend(buf, w, h, int(cx) + dx, int(cy) + dy,
                          color[0], color[1], color[2], color[3])


def draw_polyline(buf, w, h, pts, width, color):
    for i in range(len(pts) - 1):
        draw_line(buf, w, h, pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1], width, color)


def downscale(src, sw, sh, dw, dh):
    dst = canvas(dw, dh)
    fx = sw / dw
    fy = sh / dh
    for y in range(dh):
        for x in range(dw):
            r = g = b = a = n = 0
            for sy in range(int(y * fy), max(int(y * fy) + 1, int((y + 1) * fy))):
                for sx in range(int(x * fx), max(int(x * fx) + 1, int((x + 1) * fx))):
                    i = (sy * sw + sx) * 4
                    r += src[i]
                    g += src[i + 1]
                    b += src[i + 2]
                    a += src[i + 3]
                    n += 1
            i = (y * dw + x) * 4
            dst[i] = r // n
            dst[i + 1] = g // n
            dst[i + 2] = b // n
            dst[i + 3] = a // n
    return dst


def make_launcher():
    S = 512
    buf = canvas(S, S)
    # 背景：蓝色渐变圆角方块
    fill_round_rect(buf, S, S, 8, 8, S - 8, S - 8, 112, (30, 79, 191, 255), (76, 134, 248, 255))
    # 手机机身
    fill_round_rect(buf, S, S, 168, 96, 344, 416, 44, (255, 255, 255, 255))
    # 屏幕
    fill_round_rect(buf, S, S, 190, 130, 322, 382, 26, (47, 111, 237, 255))
    # 裂纹
    draw_polyline(buf, S, S, [(258, 118), (232, 196), (274, 236), (238, 306), (266, 392)], 8,
                  (255, 255, 255, 235))
    # 冲击放射线
    draw_line(buf, S, S, 150, 430, 108, 470, 14, (255, 255, 255, 210))
    draw_line(buf, S, S, 256, 442, 256, 486, 14, (255, 255, 255, 210))
    draw_line(buf, S, S, 362, 430, 404, 470, 14, (255, 255, 255, 210))
    return buf, S, S


def make_stat_icon():
    S = 96
    buf = canvas(S, S)
    # 水滴：圆 + 三角
    cx, cy, r = 48, 62, 26
    for y in range(cy - r, cy + r + 1):
        for x in range(cx - r, cx + r + 1):
            if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                blend(buf, S, S, x, y, 255, 255, 255, 255)
    for y in range(14, cy):
        t = (y - 14) / float(cy - 14)
        half = int(4 + (r - 2) * t)
        for x in range(cx - half, cx + half + 1):
            blend(buf, S, S, x, y, 255, 255, 255, 255)
    return buf, S, S


def main():
    lbuf, lw, lh = make_launcher()
    for folder, size in MIPMAPS.items():
        out = os.path.join(RES, "mipmap-" + folder, "ic_launcher.png")
        write_png(out, size, size, downscale(lbuf, lw, lh, size, size))
        print("icon:", out)
    save_preview = os.path.join(ROOT, "dist", "icon-512.png")
    write_png(save_preview, lw, lh, lbuf)
    print("preview:", save_preview)

    sbuf, sw, sh = make_stat_icon()
    for folder, size in DRAWABLES.items():
        out = os.path.join(RES, "drawable-" + folder, "ic_stat_drop.png")
        write_png(out, size, size, downscale(sbuf, sw, sh, size, size))
        print("stat:", out)


if __name__ == "__main__":
    main()

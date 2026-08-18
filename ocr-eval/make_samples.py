#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
生成合成通用单据样本（PIL），与 dataset.json 中的 expected 保持一致。
用途：在没有真实单据扫描件时，让 ocr-eval 评测门禁端到端可跑。
有真实单据扫描件后，把图片放入 samples/ 并同步 expected 即可。

渲染逻辑与单据类型无关：标量字段按「中文key: 值」逐行绘制，
第一个数组字段自动绘制为明细表（表头取元素字段名的并集）。

用法：python make_samples.py
"""

import json
import os
import sys

from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
DATASET = os.path.join(HERE, "dataset.json")
SAMPLES_DIR = os.path.join(HERE, "samples")


def find_font(size):
    """优先找一个支持中文的 TrueType 字体，找不到时退回拉丁字体，最后用 PIL 默认位图字体。
    注意：样本图片中必须正确显示中文 label，模型才能识别。"""
    candidates = [
        # 中文优先（Windows）
        r"C:\Windows\Fonts\msyh.ttc",
        r"C:\Windows\Fonts\msyhbd.ttc",
        r"C:\Windows\Fonts\simhei.ttf",
        r"C:\Windows\Fonts\simsun.ttc",
        # Linux 常见中文（Noto CJK / WenQuanYi）
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc",
        "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc",
        # macOS
        "/System/Library/Fonts/PingFang.ttc",
        "/Library/Fonts/Songti.ttc",
        # 拉丁（兜底，无法渲染中文）
        r"C:\Windows\Fonts\arial.ttf",
        r"C:\Windows\Fonts\segoeui.ttf",
        r"C:\Windows\Fonts\calibri.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
        "/System/Library/Fonts/Helvetica.ttc",
    ]
    for path in candidates:
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, size)
            except Exception:
                continue
    return ImageFont.load_default()


def render(case):
    """根据 expected 渲染一张通用单据图片（结构自适应）。"""
    e = case["expected"]
    width, height = 1100, 900
    image = Image.new("RGB", (width, height), "white")
    draw = ImageDraw.Draw(image)
    title_font = find_font(30)
    label_font = find_font(22)
    value_font = find_font(24)
    header_font = find_font(22)
    row_font = find_font(21)

    draw.rectangle([20, 20, width - 20, height - 20], outline="black", width=3)
    doc_type = str(e.get("单据类型", "DOCUMENT"))
    draw.text((40, 40), doc_type.upper(), fill="black", font=title_font)
    draw.line([40, 85, width - 40, 85], fill="black", width=2)

    # 标量字段：中文key: 值
    y = 105
    for key, value in e.items():
        if isinstance(value, (list, dict)):
            continue
        draw.text((60, y), f"{key}:", fill="black", font=label_font)
        draw.text((300, y), str(value), fill="black", font=value_font)
        y += 42

    # 明细表：第一个数组字段（表头取元素字段名的并集，保持出现顺序）
    list_field = next(((k, v) for k, v in e.items()
                       if isinstance(v, list) and v), None)
    if list_field:
        rows = list_field[1]
        y += 15
        headers = []
        for row in rows:
            for h in row.keys():
                if h not in headers:
                    headers.append(h)
        col_w = (width - 120) // max(len(headers), 1)
        draw.rectangle([60, y, width - 60, y + 45], outline="black", width=2)
        for ci, h in enumerate(headers):
            draw.text((75 + ci * col_w, y + 7), h, fill="black", font=header_font)
        y += 45
        for row in rows:
            draw.rectangle([60, y, width - 60, y + 38], outline="black", width=1)
            for ci, h in enumerate(headers):
                draw.text((75 + ci * col_w, y + 6), str(row.get(h, "")), fill="black", font=row_font)
            y += 38

    os.makedirs(SAMPLES_DIR, exist_ok=True)
    out = os.path.join(SAMPLES_DIR, case["image"].split("/")[-1])
    image.save(out)
    print(f"生成 {out}")


def main():
    with open(DATASET, "r", encoding="utf-8") as f:
        dataset = json.load(f)
    for case in dataset["cases"]:
        render(case)
    print(f"完成，共 {len(dataset['cases'])} 个样本")


if __name__ == "__main__":
    sys.exit(main())

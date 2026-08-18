#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Lili OCR 识别 · 质量回归闸门

用途：每次改 OCR 提示词 / 模型 / 字段结构后跑一遍，防止识别精度悄悄回退。
借鉴 qa-eval/gate.py 的「评测集 + 闸门」思路，指标面向 OCR：
识别结果 JSON 的 key 为中文（单据编号/开票日期/买方/品名…），value 为字段值。

  field_f1         字段级 F1：模型输出的字段与标准答案的匹配程度
  value_accuracy   值准确率：匹配上的标准字段占比（字符串精确 / 数字近似）

闸门阈值（dataset.json 的 meta.gate 可覆盖）：
  field_f1 >= 0.9 且 value_accuracy >= 0.85

环境变量：
  OCR_API_URL  识别接口完整 URL，默认 http://localhost:10000/api/ocr/recognize
  OCR_TOKEN    JWT（Bearer 后内容），collect 步骤需要
"""

import argparse
import base64
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))

OCR_API_URL = os.environ.get("OCR_API_URL") or "http://localhost:10000/api/ocr/recognize"
OCR_TOKEN = os.environ.get("OCR_TOKEN")


def env_or(name, default=None):
    v = os.environ.get(name)
    return v if v not in (None, "") else default


# ----------------------------- 评测指标 -----------------------------
def flatten(obj, prefix=""):
    """把结果拍平成 {path: value}，数组带索引。"""
    out = {}
    if isinstance(obj, dict):
        for k, v in obj.items():
            key = f"{prefix}.{k}" if prefix else k
            if isinstance(v, (dict, list)):
                out.update(flatten(v, key))
            else:
                out[key] = v
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            key = f"{prefix}[{i}]"
            if isinstance(v, (dict, list)):
                out.update(flatten(v, key))
            else:
                out[key] = v
    return out


def numeric_approx(a, b, rel=0.01, abs_tol=0.5):
    from decimal import Decimal, InvalidOperation
    try:
        x, y = Decimal(str(a)), Decimal(str(b))
    except (InvalidOperation, TypeError, ValueError):
        return False
    tol = max(abs(x), abs(y)) * Decimal(str(rel))
    tol = max(tol, Decimal(str(abs_tol)))
    return abs(x - y) <= tol


def values_match(expected, actual):
    if isinstance(expected, bool) or isinstance(actual, bool):
        return expected == actual
    if isinstance(expected, (int, float)) and isinstance(actual, (int, float)):
        return numeric_approx(expected, actual)
    return str(expected).strip().lower() == str(actual).strip().lower()


def field_metrics(expected_flat, actual_flat):
    expected_keys = set(expected_flat.keys())
    actual_keys = set(actual_flat.keys())
    matched = 0
    for key in expected_keys & actual_keys:
        if values_match(expected_flat[key], actual_flat[key]):
            matched += 1
    precision = matched / len(actual_keys) if actual_keys else 0.0
    recall = matched / len(expected_keys) if expected_keys else 0.0
    f1 = 2 * precision * recall / (precision + recall) if (precision + recall) > 0 else 0.0
    value_accuracy = matched / len(expected_keys) if expected_keys else 0.0
    return {"precision": precision, "recall": recall, "f1": f1,
            "value_accuracy": value_accuracy, "matched": matched,
            "expected_count": len(expected_keys), "actual_count": len(actual_keys)}


# ----------------------------- collect -----------------------------
def cmd_collect(dataset, out_path):
    # requests 仅 collect 需要（需联网），judge 离线可跑
    import requests

    if not OCR_TOKEN:
        raise RuntimeError("collect 需要 OCR_TOKEN（JWT）")
    raw = []
    for case in dataset["cases"]:
        image_path = os.path.join(HERE, case["image"])
        print(f"  识别 {case['id']}: {image_path}")
        if not os.path.exists(image_path):
            print(f"    [warn] 样本图片不存在: {image_path}（先运行 python make_samples.py）", file=sys.stderr)
            raw.append({"id": case["id"], "image": case["image"], "error": "sample missing",
                        "expected": case.get("expected"), "data": None})
            continue
        with open(image_path, "rb") as f:
            b64 = base64.b64encode(f.read()).decode()
        data_url = "data:image/png;base64," + b64
        try:
            resp = requests.post(
                OCR_API_URL,
                json={"recogTypeCode": case["recog_type"], "images": [data_url]},
                headers={"Authorization": f"Bearer {OCR_TOKEN}", "Content-Type": "application/json"},
                timeout=180)
            resp.raise_for_status()
            rj = resp.json()
        except Exception as e:
            print(f"    [warn] 接口调用失败: {e}", file=sys.stderr)
            raw.append({"id": case["id"], "image": case["image"], "error": str(e),
                        "expected": case.get("expected"), "data": None})
            continue
        best = rj.get("bestResult") or {}
        raw.append({
            "id": case["id"],
            "image": case["image"],
            "taskNo": rj.get("taskNo"),
            "qualityScore": rj.get("qualityScore"),
            "success": rj.get("success"),
            "expected": case.get("expected"),
            "data": best.get("data"),
            "issues": best.get("issues"),
            "error": None,
        })
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(raw, f, ensure_ascii=False, indent=2)
    print(f"collect 完成，写入 {out_path}（{len(raw)} 条）")


# ----------------------------- judge -----------------------------
def cmd_judge(raw_path, dataset, out_path):
    with open(raw_path, "r", encoding="utf-8") as f:
        raw = json.load(f)
    gate = (dataset.get("meta") or {}).get("gate") or {}
    f1_min = float(gate.get("field_f1_min", 0.9))
    acc_min = float(gate.get("value_accuracy_min", 0.85))

    results = []
    fails = 0
    for item in raw:
        expected = item.get("expected") or {}
        data = item.get("data")
        if not data or not isinstance(data, dict):
            results.append({"id": item["id"], "passed": False,
                            "note": item.get("error") or "模型未返回有效结果",
                            "metrics": None})
            fails += 1
            continue
        metrics = field_metrics(flatten(expected), flatten(data))
        passed = (metrics["f1"] >= f1_min and metrics["value_accuracy"] >= acc_min)
        if not passed:
            fails += 1
        results.append({
            "id": item["id"],
            "qualityScore": item.get("qualityScore"),
            "success": item.get("success"),
            "field_f1": metrics["f1"],
            "value_accuracy": metrics["value_accuracy"],
            "matched": metrics["matched"],
            "expected_count": metrics["expected_count"],
            "actual_count": metrics["actual_count"],
            "passed": passed,
            "note": "" if passed else f"未达闸门(F1≥{f1_min}, 准确率≥{acc_min})",
        })

    report = {
        "gate": {"field_f1_min": f1_min, "value_accuracy_min": acc_min,
                 "failed": fails, "total": len(results)},
        "results": results,
    }
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)

    passed_list = [r for r in results if r["passed"]]
    print("\n==== OCR 评测汇总 ====")
    print(f"样本: {len(results)}，通过闸门 {len(passed_list)}，未通过 {fails}")
    for r in results:
        print(f"  {r['id']}: passed={r['passed']}"
              + (f" f1={r.get('field_f1'):.3f} acc={r.get('value_accuracy'):.3f}"
                 if r.get("field_f1") is not None else "")
              + (f" note={r.get('note')}" if r.get("note") else ""))
    print(f"报告已写入 {out_path}")
    if fails > 0:
        print(f"\n[闸门失败] 存在 {fails} 条样本低于阈值，请排查提示词/模型/字段结构。")
        return 1
    print("\n[闸门通过] 通用识别精度达标。")
    return 0


# ----------------------------- main -----------------------------
def load_dataset(path):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def main():
    ap = argparse.ArgumentParser(description="Lili OCR 识别质量闸门")
    sub = ap.add_subparsers(dest="cmd", required=True)

    pc = sub.add_parser("collect", help="调用识别接口收集结果")
    pc.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pc.add_argument("--out", default=os.path.join(HERE, "results.raw.json"))

    pj = sub.add_parser("judge", help="计算指标并判定闸门")
    pj.add_argument("--raw", default=os.path.join(HERE, "results.raw.json"))
    pj.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pj.add_argument("--out", default=os.path.join(HERE, "results.json"))

    pr = sub.add_parser("run", help="collect + judge 连续执行")
    pr.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pr.add_argument("--out", default=os.path.join(HERE, "results.json"))

    args = ap.parse_args()
    dataset = load_dataset(args.dataset)
    if args.cmd == "collect":
        cmd_collect(dataset, args.out)
        return 0
    if args.cmd == "judge":
        return cmd_judge(args.raw, dataset, args.out)
    if args.cmd == "run":
        raw_path = os.path.join(HERE, "results.raw.json")
        cmd_collect(dataset, raw_path)
        return cmd_judge(raw_path, dataset, args.out)
    return 1


if __name__ == "__main__":
    sys.exit(main())

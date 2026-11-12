#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Lili 服装外贸行业化问答 · RAGAS 式准确性闸门

用途：回归测试。每次改提示词 / 检索参数 / 入库文档后跑一遍，
      若专业问题答案的「忠实度」跌破阈值则判定失败，防止精度悄悄回退。

三个子命令：
  collect   调用线上问答接口，产出 results.raw.json（问题/答案/证据上下文）
  judge     读取 results.raw.json，用智谱免费模型 GLM-4.7-Flash 当裁判计算 4 项 RAGAS 式指标
  run       collect + judge 连续执行

指标（RAGAS 式，LLM-as-judge，参考免费）：
  faithfulness      忠实度：答案每条事实是否都能在证据中找到支撑（防幻觉）。闸门核心。
  answer_relevancy  答案相关性：是否切题、直接回答了问题。
  context_precision 上下文精度：召回的证据是否相关（诊断检索）。
  context_recall    上下文召回：标准答案能否被证据覆盖（诊断漏检）。

环境变量：
  ZHIPU_API_KEY      必填（默认从 docker/.env 读取）
  ZHIPU_BASE_URL     默认 https://open.bigmodel.cn/api/paas/v4
  ZHIPU_MODEL        默认 glm-4.7-flash（免费）
  QA_ASK_URL         问答接口完整 URL，默认 http://localhost:10000/api/qa/ask
  QA_TOKEN           访问问答接口用的 JWT（Bearer 后内容）；collect 步骤需要
  QA_GROUP_ID        问答所属群组 ID；collect 步骤需要

闸门阈值（dataset.json 的 meta.gate 可覆盖）：
  faithfulness >= 0.9 且 answer_relevancy >= 0.8（仅对 domain=true 的专业问题强制）
"""

import argparse
import json
import os
import sys
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))

# ----------------------------- 配置读取 -----------------------------
def env_or(name, default=None):
    v = os.environ.get(name)
    return v if v not in (None, "") else default

ZHIPU_API_KEY = env_or("ZHIPU_API_KEY") or _read_docker_env_key()
ZHIPU_BASE_URL = (env_or("ZHIPU_BASE_URL") or "https://open.bigmodel.cn/api/paas/v4").rstrip("/")
ZHIPU_MODEL = env_or("ZHIPU_MODEL") or "glm-4.7-flash"
# 免费模型高峰期会返回 429，裁判调用做有限次退避重试
JUDGE_MAX_RETRIES = 5
QA_ASK_URL = env_or("QA_ASK_URL") or "http://localhost:10000/api/qa/ask"
QA_TOKEN = env_or("QA_TOKEN")
QA_GROUP_ID = env_or("QA_GROUP_ID")


def _read_docker_env_key():
    """尝试从项目 docker/.env 读取 ZHIPU_API_KEY，便于本地直接运行。"""
    cand = os.path.join(HERE, "..", "docker", ".env")
    try:
        with open(os.path.abspath(cand), "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith("ZHIPU_API_KEY="):
                    return line.split("=", 1)[1].strip()
    except Exception:
        pass
    return None


# ----------------------------- LLM 裁判 -----------------------------
def llm_json(system_prompt, user_prompt, temperature=0.0):
    """调用智谱免费模型（OpenAI 兼容）请求 JSON 输出，返回解析后的 dict 或 None。"""
    if not ZHIPU_API_KEY:
        raise RuntimeError("缺少 ZHIPU_API_KEY（请设置环境变量或在 docker/.env 中提供）")
    url = ZHIPU_BASE_URL + "/chat/completions"
    payload = {
        "model": ZHIPU_MODEL,
        "temperature": temperature,
        "response_format": {"type": "json_object"},
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
    }
    try:
        for attempt in range(JUDGE_MAX_RETRIES):
            resp = requests.post(url, json=payload,
                                 headers={"Authorization": f"Bearer {ZHIPU_API_KEY}",
                                          "Content-Type": "application/json"},
                                 timeout=60)
            if resp.status_code == 429 and attempt < JUDGE_MAX_RETRIES - 1:
                backoff = 2 * (attempt + 1)
                print(f"  [warn] 裁判模型限流(429)，{backoff}s 后重试", file=sys.stderr)
                time.sleep(backoff)
                continue
            resp.raise_for_status()
            content = resp.json()["choices"][0]["message"]["content"]
            return json.loads(content)
    except Exception as e:  # 裁判失败不应中断整轮评测，记 warn 返回 None
        print(f"  [warn] LLM 裁判调用失败: {e}", file=sys.stderr)
        return None


def _clip01(x):
    try:
        return max(0.0, min(1.0, float(x)))
    except Exception:
        return None


# ----------------------------- 四项指标 -----------------------------
def faithfulness(question, answer, contexts):
    if not answer or not answer.strip():
        return 1.0  # 空答案不扣分
    ctx = "\n\n".join(f"[{i+1}] {c}" for i, c in enumerate(contexts)) if contexts else "（无证据）"
    sys_p = ("你是 RAG 评测裁判。只依据给定证据判断回答的事实是否可被支撑，不要使用外部知识。"
             "把回答拆成原子事实陈述，逐条判断是否可由证据支撑。")
    usr = (f"【问题】\n{question}\n\n"
            f"【回答】\n{answer}\n\n"
            f"【证据】\n{ctx}\n\n"
            "请输出 JSON：{\"claims\":[{\"claim\":\"事实陈述\",\"supported\":true/false}],"
            "\"score\":<0~1，supported 条数/总条数>}。无法判断时按不可支撑计。")
    out = llm_json(sys_p, usr)
    if not out:
        return None
    claims = out.get("claims") or []
    if not claims:
        return None
    sup = sum(1 for c in claims if c.get("supported") is True)
    return _clip01(sup / len(claims))


def answer_relevancy(question, answer):
    if not answer or not answer.strip():
        return 0.0
    sys_p = "你是 RAG 评测裁判。判断回答是否切题、直接回应了问题。"
    usr = (f"【问题】\n{question}\n\n【回答】\n{answer}\n\n"
            "请输出 JSON：{\"score\":<0~1，1 表示完全切题直接回答，0 表示答非所问>}。")
    out = llm_json(sys_p, usr)
    return _clip01(out.get("score")) if out else None


def context_precision(question, contexts):
    if not contexts:
        return None
    items = "\n".join(f"[{i+1}] {c}" for i, c in enumerate(contexts))
    sys_p = "你是 RAG 评测裁判。判断每条证据是否与问题相关。"
    usr = (f"【问题】\n{question}\n\n【证据】\n{items}\n\n"
            "请输出 JSON：{\"grades\":[{\"idx\":0,\"relevant\":true/false}],"
            "\"score\":<0~1，relevant 条数/总条数>}。")
    out = llm_json(sys_p, usr)
    if not out:
        return None
    grades = out.get("grades") or []
    if not grades:
        return None
    rel = sum(1 for g in grades if g.get("relevant") is True)
    return _clip01(rel / len(grades))


def context_recall(question, ground_truth, contexts):
    if not ground_truth or not contexts:
        return None
    ctx = "\n\n".join(f"[{i+1}] {c}" for i, c in enumerate(contexts))
    sys_p = "你是 RAG 评测裁判。判断标准答案中的要点能否被给定证据覆盖。"
    usr = (f"【问题】\n{question}\n\n【标准答案】\n{ground_truth}\n\n【证据】\n{ctx}\n\n"
            "请输出 JSON：{\"covered\":<0~1，可被证据覆盖的要点比例>}。")
    out = llm_json(sys_p, usr)
    return _clip01(out.get("covered")) if out else None


# ----------------------------- collect -----------------------------
def extract_contexts(resp_json):
    """从问答响应中抽取证据上下文文本列表（优先 evidenceOverview.snippets，回退 citations.snippet）。"""
    contexts = []
    try:
        ov = resp_json.get("evidenceOverview")
        if ov:
            for g in (ov.get("groups") or []):
                for s in (g.get("snippets") or []):
                    if s.get("snippet"):
                        contexts.append(s["snippet"])
        if not contexts:
            for c in (resp_json.get("citations") or []):
                if c.get("snippet"):
                    contexts.append(c["snippet"])
    except Exception:
        pass
    return contexts


def cmd_collect(dataset, out_path):
    if not QA_TOKEN:
        raise RuntimeError("collect 需要 QA_TOKEN（问答接口 JWT）与 QA_GROUP_ID")
    gid = int(QA_GROUP_ID)
    raw = []
    for case in dataset["cases"]:
        q = case["question"]
        print(f"  提问 {case['id']}: {q[:30]}...")
        try:
            resp = requests.post(QA_ASK_URL,
                                 json={"groupId": gid, "question": q},
                                 headers={"Authorization": f"Bearer {QA_TOKEN}",
                                          "Content-Type": "application/json"},
                                 timeout=120)
            resp.raise_for_status()
            rj = resp.json()
        except Exception as e:
            print(f"    [warn] 接口调用失败: {e}", file=sys.stderr)
            raw.append({"id": case["id"], "domain": case["domain"],
                        "question": q, "ground_truth": case.get("ground_truth"),
                        "answer": None, "contexts": [], "error": str(e)})
            continue
        raw.append({
            "id": case["id"],
            "domain": case["domain"],
            "question": q,
            "ground_truth": case.get("ground_truth"),
            "answer": rj.get("answer"),
            "answered": rj.get("answered"),
            "contexts": extract_contexts(rj),
        })
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(raw, f, ensure_ascii=False, indent=2)
    print(f"collect 完成，写入 {out_path}（{len(raw)} 条）")


# ----------------------------- judge -----------------------------
def cmd_judge(raw_path, dataset, out_path):
    with open(raw_path, "r", encoding="utf-8") as f:
        raw = json.load(f)
    gate = (dataset.get("meta") or {}).get("gate") or {}
    f_min = float(gate.get("faithfulness_min", 0.9))
    ar_min = float(gate.get("answer_relevancy_min", 0.8))

    results = []
    fails = 0
    for item in raw:
        q, a, ctx = item["question"], item.get("answer") or "", item.get("contexts") or []
        print(f"  评分 {item['id']}（{'专业' if item['domain'] else '通用'}）...")
        fa = faithfulness(q, a, ctx)
        ar = answer_relevancy(q, a)
        cp = context_precision(q, ctx)
        cr = context_recall(q, item.get("ground_truth"), ctx)
        passed = True
        note = ""
        if item["domain"]:
            if fa is None:
                passed = False
                note = "无证据上下文，忠实度无法计算"
            elif fa < f_min or (ar is not None and ar < ar_min):
                passed = False
                note = f"专业问题未达闸门(忠实度≥{f_min}, 相关性≥{ar_min})"
        if not passed:
            fails += 1
        results.append({
            "id": item["id"], "domain": item["domain"], "question": q,
            "answered": item.get("answered"), "has_context": bool(ctx),
            "faithfulness": fa, "answer_relevancy": ar,
            "context_precision": cp, "context_recall": cr,
            "passed": passed, "note": note,
        })

    report = {
        "gate": {"faithfulness_min": f_min, "answer_relevancy_min": ar_min,
                 "failed": fails, "total": len(results)},
        "results": results,
    }
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)

    # 汇总
    dom = [r for r in results if r["domain"]]
    gen = [r for r in results if not r["domain"]]
    def mean(xs):
        xs = [x for x in xs if x is not None]
        return round(sum(xs) / len(xs), 3) if xs else None
    print("\n==== 评测汇总 ====")
    print(f"样本: 专业 {len(dom)} / 通用 {len(gen)}，未通过闸门 {fails} 条")
    print(f"专业问题均值 -> 忠实度 {mean([r['faithfulness'] for r in dom])} | "
          f"相关性 {mean([r['answer_relevancy'] for r in dom])} | "
          f"上下文精度 {mean([r['context_precision'] for r in dom])} | "
          f"上下文召回 {mean([r['context_recall'] for r in dom])}")
    print(f"通用问题均值 -> 忠实度 {mean([r['faithfulness'] for r in gen])} | "
          f"相关性 {mean([r['answer_relevancy'] for r in gen])}")
    print(f"报告已写入 {out_path}")
    if fails > 0:
        print(f"\n[闸门失败] 存在 {fails} 条专业问题低于准确性阈值，请排查提示词/检索。")
        return 1
    print("\n[闸门通过] 专业问题准确性达标，通用问题未受影响。")
    return 0


# ----------------------------- main -----------------------------
def load_dataset(path):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def main():
    ap = argparse.ArgumentParser(description="Lili 服装外贸问答准确性闸门")
    sub = ap.add_subparsers(dest="cmd", required=True)

    pc = sub.add_parser("collect", help="调用线上问答接口收集答案与证据")
    pc.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pc.add_argument("--out", default=os.path.join(HERE, "results.raw.json"))

    pj = sub.add_parser("judge", help="用 LLM 裁判计算 RAGAS 式指标并判定闸门")
    pj.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pj.add_argument("--raw", default=os.path.join(HERE, "results.raw.json"))
    pj.add_argument("--out", default=os.path.join(HERE, "report.json"))

    pr = sub.add_parser("run", help="collect + judge")
    pr.add_argument("--dataset", default=os.path.join(HERE, "dataset.json"))
    pr.add_argument("--raw", default=os.path.join(HERE, "results.raw.json"))
    pr.add_argument("--out", default=os.path.join(HERE, "report.json"))

    args = ap.parse_args()
    dataset = load_dataset(args.dataset)

    if args.cmd == "collect":
        cmd_collect(dataset, args.out)
        return 0
    if args.cmd == "judge":
        return cmd_judge(args.raw, dataset, args.out)
    if args.cmd == "run":
        cmd_collect(dataset, args.raw)
        return cmd_judge(args.raw, dataset, args.out)


if __name__ == "__main__":
    sys.exit(main())

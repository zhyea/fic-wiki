#!/usr/bin/env python3
"""抽取探针：直接打 Ollama，看原始返回与 done_reason。

用于判定「JSON 被截断」到底是 num_predict 上限还是上下文/其它原因。
"""
from __future__ import annotations

import json
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHAPTERS = ROOT / "content" / "chapters"

SYSTEM = """你是中文武侠小说的人物抽取器。严格按规则输出：
1) 列出文本中出现的所有人物名，包括对白说话者、被称呼者、旁白叙述者、仅被提及者；
2) 不要只挑主角，配角与只出现过一次的人物也要列；
3) name 只写人名本身，不要带"姑娘""大人""掌门""公子"等称谓后缀；
4) quote 必须是原文中逐字出现的连续片段，40 字以内，禁止改写、拼接、补标点；
5) relations 只在双方都是本段出现的人物时才填，kind 只能取：血亲/师徒/同门/盟友/主仆/恋慕/敌对/宿敌；
6) 不确定的关系不要写，宁可少写。"""

SCHEMA = {
    "type": "object",
    "properties": {
        "characters": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "name": {"type": "string"},
                    "aliases": {"type": "array", "items": {"type": "string"}},
                    "quote": {"type": "string"},
                },
                "required": ["name", "quote"],
            },
        },
        "relations": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "from": {"type": "string"},
                    "to": {"type": "string"},
                    "kind": {
                        "type": "string",
                        "enum": ["血亲", "师徒", "同门", "盟友", "主仆", "恋慕", "敌对", "宿敌"],
                    },
                    "quote": {"type": "string"},
                },
                "required": ["from", "to", "kind", "quote"],
            },
        },
    },
    "required": ["characters"],
}


def body_of(chapter_id: str) -> str:
    text = (CHAPTERS / f"{chapter_id}.md").read_text(encoding="utf-8")
    end = text.find("\n---", 3)
    return text[end + 4:] if end > 0 else text


def chunk(body: str, target: int = 1800, overlap: int = 220) -> list[str]:
    paras = [p.strip() for p in body.split("\n\n") if p.strip()]
    chunks, cur = [], ""
    for p in paras:
        if cur and len(cur) + len(p) + 1 > target:
            chunks.append(cur.strip())
            tail = cur.strip()[-overlap:] if len(cur.strip()) > overlap else ""
            cur = (tail + "\n\n") if tail else ""
        cur += p + "\n\n"
    if cur.strip():
        chunks.append(cur.strip())
    return chunks


def call(model: str, content: str, num_ctx: int, num_predict: int, think: bool) -> dict:
    payload = {
        "model": model,
        "messages": [
            {"role": "system", "content": SYSTEM},
            {"role": "user", "content": content},
        ],
        "stream": False,
        "think": think,
        "format": SCHEMA,
        "options": {"num_ctx": num_ctx, "temperature": 0.1, "num_predict": num_predict},
        "keep_alive": "20m",
    }
    req = urllib.request.Request(
        "http://127.0.0.1:11434/api/chat",
        data=json.dumps(payload).encode(),
        headers={"Content-Type": "application/json"},
    )
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=900) as resp:
        body = json.loads(resp.read().decode("utf-8"))
    body["_elapsed"] = round(time.time() - t0, 1)
    return body


def main() -> int:
    model = sys.argv[1] if len(sys.argv) > 1 else "gpt-oss:20b"
    chapter = sys.argv[2] if len(sys.argv) > 2 else "c0001"
    num_predict = int(sys.argv[3]) if len(sys.argv) > 3 else 2000
    chunk_chars = int(sys.argv[4]) if len(sys.argv) > 4 else 1800
    num_ctx = int(sys.argv[5]) if len(sys.argv) > 5 else 8192

    chunks = chunk(body_of(chapter), chunk_chars)
    target = chunks[0]
    print(f"model={model} chunk_chars={len(target)} num_predict={num_predict} num_ctx={num_ctx}")

    r = call(model, target, num_ctx, num_predict, False)
    msg = r.get("message", {})
    content = msg.get("content", "")
    print(f"done_reason={r.get('done_reason')} elapsed={r['_elapsed']}s")
    print(f"prompt_tokens={r.get('prompt_eval_count')} eval_tokens={r.get('eval_count')}")
    print(f"content_chars={len(content)} thinking_chars={len(msg.get('thinking') or '')}")
    print("--- head 400 ---")
    print(content[:400])
    print("--- tail 300 ---")
    print(content[-300:])
    try:
        data = json.loads(content)
        print(f"解析成功 characters={len(data.get('characters', []))} relations={len(data.get('relations', []))}")
    except Exception as e:
        print(f"解析失败: {e}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

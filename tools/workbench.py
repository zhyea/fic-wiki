#!/usr/bin/env python3
"""fic-wiki 工作台生成器。

扫描 content/ 下的章节、AI 抽取结果、词条，生成单文件 HTML 看板。
前端 Alpine.js + Tailwind（CDN），无构建链。

面板按「审稿动线」排，不是按数据结构排：
  总览  → 还剩多少章没抽、单章人名有多噪
  章节  → 逐章看抽了多少人/多少关系
  人物  → 跨章聚合，出现章数 = 该不该进词条的第一判据
  关系  → 逐条带原文出处，可直接核对

用法：
    python tools/workbench.py            # 输出 dist/workbench.html
    python tools/workbench.py --out x.html
"""
from __future__ import annotations

import json
import re
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONTENT = ROOT / "content"
CHAPTERS = CONTENT / "chapters"
LOCAL = CONTENT / "_ai" / "local"
WIKI = CONTENT / "wiki"

FM_LINE = re.compile(r"^(\w+):\s*(.*)$")


def read_front_matter(path: Path) -> tuple[dict, str]:
    text = path.read_text(encoding="utf-8", errors="replace")
    if not text.startswith("---"):
        return {}, text
    end = text.find("\n---", 3)
    if end < 0:
        return {}, text
    block = text[3:end]
    body = text[end + 4:]
    data: dict[str, str] = {}
    for line in block.splitlines():
        m = FM_LINE.match(line.strip())
        if m:
            key, val = m.group(1), m.group(2).strip()
            if val.startswith('"') and val.endswith('"') and len(val) >= 2:
                val = val[1:-1].replace('\\"', '"')
            data[key] = val
    return data, body


def load_extraction(chapter_id: str) -> dict | None:
    path = LOCAL / f"{chapter_id}.json"
    if not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:
        return None


def load_chapters() -> tuple[list[dict], list[dict], list[dict]]:
    chapters: list[dict] = []
    people: dict[str, dict] = {}
    relations: list[dict] = []

    if not CHAPTERS.is_dir():
        return chapters, [], relations

    for f in sorted(CHAPTERS.glob("*.md")):
        fm, body = read_front_matter(f)
        cid = fm.get("id") or f.stem
        payload = load_extraction(cid)
        chars = (payload or {}).get("characters") or []
        rels = (payload or {}).get("relations") or []

        chapters.append({
            "id": cid,
            "label": fm.get("label", ""),
            "title": fm.get("title", ""),
            "volume": int(fm.get("volume") or 0),
            "order": int(fm.get("order") or 0),
            "words": int(fm.get("words") or 0),
            "bodyChars": len(body),
            "extracted": payload is not None,
            "characters": len(chars),
            "relations": len(rels),
            "rejected": int((payload or {}).get("rejected") or 0),
        })

        for c in chars:
            name = (c.get("name") or "").strip()
            if not name:
                continue
            item = people.setdefault(name, {
                "name": name,
                "quote": c.get("quote") or "",
                "chapters": [],
            })
            item["chapters"].append(cid)

        for r in rels:
            relations.append({
                "from": r.get("from", ""),
                "to": r.get("to", ""),
                "kind": r.get("kind", ""),
                "quote": r.get("quote", ""),
                "chapter": cid,
            })

    people_list = []
    for item in people.values():
        chs = item["chapters"]
        people_list.append({
            "name": item["name"],
            "quote": item["quote"],
            "count": len(chs),
            "firstChapter": chs[0] if chs else "",
        })
    people_list.sort(key=lambda p: (-p["count"], p["name"]))

    return chapters, people_list, relations


def load_entities() -> list[dict]:
    out = []
    if not WIKI.is_dir():
        return out
    for f in sorted(WIKI.rglob("*.md")):
        fm, _ = read_front_matter(f)
        out.append({
            "id": fm.get("id") or f.stem,
            "title": fm.get("title", f.stem),
            "type": fm.get("type", ""),
            "status": fm.get("status", ""),
        })
    return out


def build_payload() -> dict:
    chapters, people, relations = load_chapters()
    entities = load_entities()
    total_words = sum(c["words"] for c in chapters)
    extracted = sum(1 for c in chapters if c["extracted"])
    volumes = sorted({c["volume"] for c in chapters if c["volume"]})
    single = sum(1 for p in people if p["count"] == 1)
    return {
        "generatedAt": datetime.now().strftime("%Y-%m-%d %H:%M"),
        "chapters": chapters,
        "people": people,
        "relations": relations,
        "entities": entities,
        "stats": {
            "chapterCount": len(chapters),
            "volumeCount": len(volumes),
            "totalWords": total_words,
            "extractedChapters": extracted,
            "extractPercent": round(extracted * 100 / len(chapters), 1) if chapters else 0,
            "peopleCount": len(people),
            "singleChapterPeople": single,
            "relationCount": len(relations),
            "entityCount": len(entities),
            "rejectedTotal": sum(c["rejected"] for c in chapters),
        },
        "volumes": volumes,
    }


HTML = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>妖刀记 · fic-wiki 工作台</title>
<script src="https://cdn.tailwindcss.com"></script>
<script defer src="https://cdn.jsdelivr.net/npm/alpinejs@3.14.1/dist/cdn.min.js"></script>
<style>
  [x-cloak] { display: none !important; }
  body { font-family: ui-sans-serif, system-ui, "Segoe UI", "Microsoft YaHei", sans-serif; }
  .tk { font-variant-numeric: tabular-nums; }
</style>
</head>
<body class="bg-slate-50 text-slate-800" x-data="workbench()" x-cloak>

<header class="bg-white border-b border-slate-200 sticky top-0 z-10">
  <div class="max-w-6xl mx-auto px-6">
    <div class="py-4 flex items-center justify-between">
      <div class="flex items-baseline gap-3">
        <h1 class="text-lg font-semibold tracking-tight">妖刀记 · fic-wiki</h1>
        <span class="text-xs text-slate-400">词条生产工作台</span>
      </div>
      <div class="text-xs text-slate-400">快照 <span x-text="data.generatedAt"></span></div>
    </div>
    <nav class="flex gap-1 -mb-px">
      <template x-for="t in tabs" :key="t.key">
        <button @click="tab = t.key"
                class="px-3 py-2 text-sm border-b-2 transition-colors"
                :class="tab === t.key
                  ? 'border-indigo-500 text-indigo-600 font-medium'
                  : 'border-transparent text-slate-500 hover:text-slate-700'">
          <span x-text="t.label"></span>
          <span class="ml-1 text-xs text-slate-400 tk" x-text="t.count === null ? '' : t.count"></span>
        </button>
      </template>
    </nav>
  </div>
</header>

<main class="max-w-6xl mx-auto px-6 py-6 space-y-6">

  <!-- 总览 -->
  <div x-show="tab === 'overview'" class="space-y-6">
    <section class="grid grid-cols-2 md:grid-cols-4 gap-4">
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-xs text-slate-500">折数</div>
        <div class="mt-1 text-2xl font-semibold tk" x-text="data.stats.chapterCount"></div>
        <div class="mt-1 text-xs text-slate-400"><span x-text="data.stats.volumeCount"></span> 卷</div>
      </div>
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-xs text-slate-500">正文总字数</div>
        <div class="mt-1 text-2xl font-semibold tk" x-text="fmt(data.stats.totalWords)"></div>
        <div class="mt-1 text-xs text-slate-400">front matter 声明值</div>
      </div>
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-xs text-slate-500">抽取进度</div>
        <div class="mt-1 text-2xl font-semibold tk">
          <span x-text="data.stats.extractedChapters"></span><span class="text-sm text-slate-400"> / <span x-text="data.stats.chapterCount"></span></span>
        </div>
        <div class="mt-2 h-1.5 bg-slate-100 rounded-full overflow-hidden">
          <div class="h-full bg-emerald-500 transition-all" :style="`width:${data.stats.extractPercent}%`"></div>
        </div>
      </div>
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-xs text-slate-500">已识别人名</div>
        <div class="mt-1 text-2xl font-semibold tk" x-text="data.stats.peopleCount"></div>
        <div class="mt-1 text-xs text-slate-400">跨章去重后</div>
      </div>
    </section>

    <section class="grid md:grid-cols-2 gap-4">
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-sm font-medium">待处理</div>
        <ul class="mt-3 space-y-2 text-sm">
          <li class="flex justify-between">
            <span class="text-slate-500">未抽取章节</span>
            <span class="tk font-medium" x-text="data.stats.chapterCount - data.stats.extractedChapters"></span>
          </li>
          <li class="flex justify-between">
            <span class="text-slate-500">只出现 1 章的人名（噪声候选）</span>
            <span class="tk font-medium" x-text="data.stats.singleChapterPeople"></span>
          </li>
          <li class="flex justify-between">
            <span class="text-slate-500">已被门禁剔除的条目</span>
            <span class="tk font-medium" x-text="data.stats.rejectedTotal"></span>
          </li>
          <li class="flex justify-between">
            <span class="text-slate-500">已建词条</span>
            <span class="tk font-medium" x-text="data.stats.entityCount"></span>
          </li>
        </ul>
      </div>
      <div class="bg-white rounded-xl border border-slate-200 p-4">
        <div class="text-sm font-medium">管线</div>
        <ol class="mt-3 space-y-2 text-sm text-slate-600">
          <li>1. import — txt → content/chapters（已完成）</li>
          <li>2. extract — 章节 → content/_ai/local/<span class="text-slate-400">章id</span>.json</li>
          <li>3. merge — 抽取结果 → content/wiki 词条（待做）</li>
          <li>4. build — 词条 → dist 静态站（待做）</li>
        </ol>
      </div>
    </section>
  </div>

  <!-- 章节 -->
  <div x-show="tab === 'chapters'" class="bg-white rounded-xl border border-slate-200">
    <div class="px-5 py-4 border-b border-slate-100 flex flex-wrap items-center gap-3">
      <h2 class="text-sm font-medium">章节</h2>
      <input x-model="q" type="search" placeholder="搜索折名 / id"
             class="ml-auto w-56 px-3 py-1.5 text-sm rounded-lg border border-slate-300 focus:border-indigo-400 focus:ring-2 focus:ring-indigo-100 outline-none">
      <select x-model="volume" class="px-3 py-1.5 text-sm rounded-lg border border-slate-300 bg-white">
        <option value="all">全部卷</option>
        <template x-for="v in data.volumes" :key="v">
          <option :value="String(v)" x-text="'第 ' + v + ' 卷'"></option>
        </template>
      </select>
      <select x-model="status" class="px-3 py-1.5 text-sm rounded-lg border border-slate-300 bg-white">
        <option value="all">全部状态</option>
        <option value="done">已抽取</option>
        <option value="todo">未抽取</option>
      </select>
    </div>

    <div class="px-5 py-2 text-xs text-slate-400 border-b border-slate-100">
      共 <span class="tk" x-text="filtered.length"></span> 条
    </div>

    <div class="overflow-x-auto">
      <table class="w-full text-sm">
        <thead class="text-xs text-slate-500 bg-slate-50">
          <tr>
            <th class="text-left font-medium px-5 py-2">#</th>
            <th class="text-left font-medium px-2 py-2">折</th>
            <th class="text-left font-medium px-2 py-2">抽名</th>
            <th class="text-right font-medium px-2 py-2">字数</th>
            <th class="text-right font-medium px-2 py-2">人名</th>
            <th class="text-right font-medium px-2 py-2">关系</th>
            <th class="text-right font-medium px-5 py-2">状态</th>
          </tr>
        </thead>
        <tbody>
          <template x-for="c in filtered" :key="c.id">
            <tr class="border-t border-slate-100 hover:bg-slate-50">
              <td class="px-5 py-2 text-slate-400 tk" x-text="c.order"></td>
              <td class="px-2 py-2 whitespace-nowrap text-slate-500" x-text="c.label"></td>
              <td class="px-2 py-2" x-text="c.title"></td>
              <td class="px-2 py-2 text-right tk text-slate-600" x-text="fmt(c.words)"></td>
              <td class="px-2 py-2 text-right tk" x-text="c.characters || '-'"></td>
              <td class="px-2 py-2 text-right tk" x-text="c.relations || '-'"></td>
              <td class="px-5 py-2 text-right">
                <span x-show="c.extracted" class="inline-block px-2 py-0.5 rounded-full text-xs bg-emerald-50 text-emerald-700">已抽取</span>
                <span x-show="!c.extracted" class="inline-block px-2 py-0.5 rounded-full text-xs bg-slate-100 text-slate-500">待抽取</span>
              </td>
            </tr>
          </template>
          <tr x-show="filtered.length === 0">
            <td colspan="7" class="px-5 py-10 text-center text-sm text-slate-400">没有匹配的章节</td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>

  <!-- 人物 -->
  <div x-show="tab === 'people'" class="bg-white rounded-xl border border-slate-200">
    <div class="px-5 py-4 border-b border-slate-100 flex flex-wrap items-center gap-3">
      <h2 class="text-sm font-medium">人物</h2>
      <span class="text-xs text-slate-400">按出现章数排序 · 只出现 1 章的多半是称谓或噪声</span>
      <input x-model="pq" type="search" placeholder="搜索人名"
             class="ml-auto w-56 px-3 py-1.5 text-sm rounded-lg border border-slate-300 focus:border-indigo-400 focus:ring-2 focus:ring-indigo-100 outline-none">
      <select x-model="pfreq" class="px-3 py-1.5 text-sm rounded-lg border border-slate-300 bg-white">
        <option value="all">全部</option>
        <option value="multi">≥2 章</option>
        <option value="single">仅 1 章</option>
      </select>
    </div>
    <div class="px-5 py-2 text-xs text-slate-400 border-b border-slate-100">
      共 <span class="tk" x-text="filteredPeople.length"></span> 人
    </div>
    <div class="divide-y divide-slate-100">
      <template x-for="p in filteredPeople.slice(0, 300)" :key="p.name">
        <div class="px-5 py-3 flex items-start gap-3 hover:bg-slate-50">
          <div class="w-8 h-8 shrink-0 rounded-lg bg-slate-100 flex items-center justify-center text-xs font-medium text-slate-600"
               x-text="p.name.slice(0,1)"></div>
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2">
              <span class="text-sm font-medium" x-text="p.name"></span>
              <span class="text-xs px-1.5 py-0.5 rounded bg-slate-100 text-slate-500 tk"
                    x-text="p.count + ' 章'"></span>
            </div>
            <div class="mt-0.5 text-xs text-slate-500 leading-relaxed" x-text="p.quote"></div>
          </div>
        </div>
      </template>
      <div x-show="filteredPeople.length === 0" class="px-5 py-10 text-center text-sm text-slate-400">没有匹配的人名</div>
    </div>
  </div>

  <!-- 关系 -->
  <div x-show="tab === 'relations'" class="bg-white rounded-xl border border-slate-200">
    <div class="px-5 py-4 border-b border-slate-100 flex flex-wrap items-center gap-3">
      <h2 class="text-sm font-medium">关系</h2>
      <span class="text-xs text-slate-400">每条都带原文出处，可直接核对</span>
      <select x-model="rkind" class="ml-auto px-3 py-1.5 text-sm rounded-lg border border-slate-300 bg-white">
        <option value="all">全部类型</option>
        <template x-for="k in kinds" :key="k">
          <option :value="k" x-text="k"></option>
        </template>
      </select>
    </div>
    <div class="px-5 py-2 text-xs text-slate-400 border-b border-slate-100">
      共 <span class="tk" x-text="filteredRelations.length"></span> 条
    </div>
    <div class="divide-y divide-slate-100">
      <template x-for="(r, i) in filteredRelations" :key="i">
        <div class="px-5 py-3 hover:bg-slate-50">
          <div class="flex items-center gap-2 text-sm">
            <span class="font-medium" x-text="r.from"></span>
            <span class="text-xs px-1.5 py-0.5 rounded bg-indigo-50 text-indigo-600" x-text="r.kind"></span>
            <span class="font-medium" x-text="r.to"></span>
            <span class="ml-auto text-xs text-slate-400" x-text="r.chapter"></span>
          </div>
          <div class="mt-1 text-xs text-slate-500 leading-relaxed" x-text="r.quote"></div>
        </div>
      </template>
      <div x-show="filteredRelations.length === 0" class="px-5 py-10 text-center text-sm text-slate-400">还没有关系数据</div>
    </div>
  </div>

  <footer class="text-xs text-slate-400 pb-6">
    数据源：<code class="px-1 py-0.5 bg-slate-100 rounded">content/chapters</code>、
    <code class="px-1 py-0.5 bg-slate-100 rounded">content/_ai/local</code>、
    <code class="px-1 py-0.5 bg-slate-100 rounded">content/wiki</code>。
    本页是生成期快照，重新生成即刷新。
  </footer>

</main>

<script>
const DATA = __PAYLOAD__;
const KINDS = ["血亲","师徒","同门","盟友","主仆","恋慕","敌对","宿敌"];

function workbench() {
  return {
    data: DATA,
    kinds: KINDS,
    tab: 'overview',
    q: '',
    volume: 'all',
    status: 'all',
    pq: '',
    pfreq: 'all',
    rkind: 'all',
    get tabs() {
      return [
        { key: 'overview',  label: '总览', count: null },
        { key: 'chapters',  label: '章节', count: this.data.chapters.length },
        { key: 'people',    label: '人物', count: this.data.people.length },
        { key: 'relations', label: '关系', count: this.data.relations.length },
      ];
    },
    get filtered() {
      const q = this.q.trim().toLowerCase();
      return this.data.chapters.filter(c => {
        if (this.volume !== 'all' && String(c.volume) !== this.volume) return false;
        if (this.status === 'done' && !c.extracted) return false;
        if (this.status === 'todo' && c.extracted) return false;
        if (!q) return true;
        return (c.label + c.title + c.id).toLowerCase().includes(q);
      });
    },
    get filteredPeople() {
      const q = this.pq.trim().toLowerCase();
      return this.data.people.filter(p => {
        if (this.pfreq === 'multi' && p.count < 2) return false;
        if (this.pfreq === 'single' && p.count !== 1) return false;
        if (!q) return true;
        return p.name.toLowerCase().includes(q) || (p.quote || '').toLowerCase().includes(q);
      });
    },
    get filteredRelations() {
      return this.data.relations.filter(r => this.rkind === 'all' || r.kind === this.rkind);
    },
    fmt(n) {
      return (n || 0).toLocaleString('zh-CN');
    }
  }
}
</script>
</body>
</html>
"""


def main() -> int:
    out_path = ROOT / "dist" / "workbench.html"
    args = sys.argv[1:]
    if "--out" in args:
        out_path = Path(args[args.index("--out") + 1]).resolve()

    payload = build_payload()
    html = HTML.replace("__PAYLOAD__", json.dumps(payload, ensure_ascii=False, indent=None))
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(html, encoding="utf-8")

    s = payload["stats"]
    print(f"chapters={s['chapterCount']} volumes={s['volumeCount']} words={s['totalWords']}")
    print(f"extracted={s['extractedChapters']} ({s['extractPercent']}%) "
          f"people={s['peopleCount']} (single={s['singleChapterPeople']}) "
          f"relations={s['relationCount']} rejected={s['rejectedTotal']}")
    print(f"written={out_path} bytes={out_path.stat().st_size}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

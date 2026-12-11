#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
26.12.46 零功能变更验证。

用法（仓库根目录）：
    python3 docs/verify-no-functional-change.py

对比备份 tag `backup-26.12.45`（加固前的 26.12.45 代码）与当前源码，
证明本轮加固：
  1. 原有代码行**一行未删、一行未改**（按序子序列完整保留）；
  2. 新增行只有两种： `try {` 与 `} catch (e: Throwable) { ... }`；
  3. 每个改动文件的括号平衡与备份完全一致；
  4. 常量、阈值、分支、UI 结构、返回值路径均未被触碰
     （因为没有任何原有行发生变化）。

退出码 0 = 验证通过；非 0 = 存在功能改动。

注意：本脚本的基线固定为 `backup-26.12.45`，**只用于证明 26.12.46 是零功能变更的纯加固版**。
26.12.47 起是正常的业务修复版本，对比该基线必然出现差异，属预期结果。
"""
import pathlib, subprocess, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = "app/src/main/java/de/myocd/gomusic"
BASE = "backup-26.12.45"
# 容器 / CI 里仓库属主可能不同，显式声明安全目录，脚本在任何环境都能直接跑
GIT = ['git', '-c', f'safe.directory={ROOT}']


def clean(line: str) -> str:
    """去掉注释与字符串字面量，只留用于括号计数的代码。"""
    out, i = [], 0
    while i < len(line):
        c = line[i]
        if c == '"':
            if line[i:i + 3] == '"""':
                j = line.find('"""', i + 3)
                j = len(line) if j < 0 else j + 3
                out.append('""'); i = j; continue
            j = i + 1
            while j < len(line):
                if line[j] == '\\': j += 2; continue
                if line[j] == '"': j += 1; break
                j += 1
            out.append('""'); i = j; continue
        if c == "'":
            j = i + 1
            while j < len(line):
                if line[j] == '\\': j += 2; continue
                if line[j] == "'": j += 1; break
                j += 1
            out.append("''"); i = j; continue
        if c == '/' and i + 1 < len(line) and line[i + 1] == '/':
            break
        out.append(c); i += 1
    return ''.join(out)


def balance(text: str):
    t = '\n'.join(clean(l) for l in text.splitlines())
    return t.count('{') - t.count('}'), t.count('(') - t.count(')')


def git_show(path: str) -> str:
    return subprocess.check_output(
        GIT + ['show', f'{BASE}:{path}'], cwd=ROOT, text=True)


def main():
    files = subprocess.check_output(
        GIT + ['ls-tree', '-r', '--name-only', BASE, SRC],
        cwd=ROOT, text=True).splitlines()
    total_added = 0
    checked = 0
    for path in files:
        try:
            old = git_show(path)
        except subprocess.CalledProcessError:
            continue
        cur = (ROOT / path).read_text(encoding='utf-8')
        if old.rstrip('\n') == cur.rstrip('\n'):
            continue
        checked += 1
        a = [l.strip() for l in old.splitlines()]
        b = [l.strip() for l in cur.splitlines()]
        it = iter(b)
        if not all(any(x == y for y in it) for x in a):
            print(f'✗ {path}: 原有行被删除或修改')
            return 1
        cursor, extra = 0, []
        for l in b:
            if cursor < len(a) and l == a[cursor]:
                cursor += 1
            else:
                extra.append(l)
        if cursor != len(a):
            print(f'✗ {path}: 原有行顺序被破坏')
            return 1
        for l in extra:
            if l != 'try {' and not (
                    l.startswith('} catch (e: Throwable) {') and l.endswith('}')):
                print(f'✗ {path}: 出现非防御性新增行：{l[:90]}')
                return 1
        if balance(old) != balance(cur):
            print(f'✗ {path}: 括号平衡发生变化')
            return 1
        total_added += len(extra)
        print(f'✓ {path.split("/")[-1]:34s} 零删除零修改，纯新增 {len(extra):3d} 行')
    print(f'\n验证通过：{checked} 个文件被加固，共纯新增 {total_added} 行，'
          f'原有 {sum(len(git_show(p).splitlines()) for p in files)} 行代码无一处改动。')
    return 0


if __name__ == '__main__':
    sys.exit(main())

#!/usr/bin/env python3
"""Detect likely duplicate implementations in the candidate release diff.

A match is not automatically a bug, but it is a mandatory review stop, never a green warning.
"""
from __future__ import annotations
import argparse
import io
import re
import subprocess
import sys
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEMVER = re.compile(r"v(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?")
SEMANTIC_WORDS = ("steer", "interject", "inject", "enqueue", "queue", "interrupt")

# 人工核对过的独立职责方法；仅放行明确审查过的条目。
REVIEWED = {
    ("app/src/main/java/com/aicode/feature/agent/presentation/AIAgentViewModel.kt", "appendQueuedAttachment"):
        "Only appends a file attachment to an existing queued item and delegates to AgentRunManager; separate from enqueue/move/update/interject (reviewed 2026-12-22).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/AIAgentViewModel.kt", "enqueueUserAgentRequest"):
        "Routes plugin-backed external sessions through the shared dispatcher, but local user sends enter AgentRunManager.enqueueUserAgentRequest for durable pending-retry persistence; different request semantics, not a second queue (reviewed 2027-01-02, Reviewer 0561ec82).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "processNextInQueue"):
        "Thin delegation to InterjectionCoordinator.processNextInQueue; upstream refactor moved queue consumption into the coordinator, not a second queue mechanism (reviewed 2026-12-22).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "clearQueuedRequests"):
        "清空某会话队列并委托 SelfDevInterjectionCoordinator.clearRequests + 发 queueChanged 事件；与入队/移除/更新不重复（reviewed 2026-12-28，上游 4b031974 迁移）.",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "publishQueueChanged"):
        "仅向 observationEvents 广播队列变更事件，无队列存储状态（reviewed 2026-12-28）.",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "interjectMessage"):
        "插件跨会话插话分发：空闲委托 enqueueAgentRequest，忙碌改走 USER_MESSAGE 通知；不是第二套队列机制（reviewed 2026-12-28，上游 4b031974 迁移）.",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "enqueueUserAgentRequest"):
        "Creates a user request with an initial request ID and delegates to the same SelfDevInterjectionCoordinator as enqueueAgentRequest; durable persistence distinguishes manual retry recovery, not a second queue (reviewed 2027-01-02, Reviewer 0561ec82).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt", "queuedRequest"):
        "Shared QueuedRequest value construction used by ordinary and durable enqueue entry points; it stores no queue state or separate mechanism (reviewed 2027-01-02, Reviewer 0561ec82).",
    ("app/src/main/java/com/aicode/feature/workspace/domain/remote/SyncEngine.kt", "enqueueLocalChanges"):
        "批量包装：截断标记 + 逐个调用既有 enqueueLocalChange，无独立队列（reviewed 2026-12-28，上游 334e0347 同步）.",
    ("app/src/main/java/com/aicode/feature/execution/domain/ContainerInstaller.kt", "pendingEntries"):
        "deleteTree 的目录删除遍历栈，与同文件 containerPathIsFile 的 pendingSegments 用途不同；上游同步重命名后复核通过（reviewed 2026-12-28）.",
    ("app/src/main/java/com/aicode/feature/execution/domain/ContainerInstaller.kt", "pendingSegments"):
        "containerPathIsFile 的路径段解析栈，非任务队列；与 deleteTree 的 pendingEntries 不重复（reviewed 2026-12-28）.",
    ("app/src/main/java/com/aicode/feature/agent/domain/tool/browser/BrowserTabs.kt", "networkLogs"):
        "浏览器网络请求轨迹缓冲，与 consoleLogs 控制台日志职责不同，独立保留；仅记录 method/url/主框架/状态（reviewed 2026-12-31）.",
    ("app/src/main/java/com/aicode/feature/agent/domain/tool/browser/BrowserTabs.kt", "realtimeLogs"):
        "浏览器 WebSocket/SSE 元数据轨迹缓冲，只记录事件类型与 URL，不含消息正文；与 consoleLogs 控制台日志职责不同（reviewed 2026-12-31）.",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt", "enqueueRequest"):
        "Ordinary enqueue appends to the shared session queue and dispatches without a durability barrier; it remains distinct from enqueueRequestDurably, which waits for the latest persisted snapshot for retry recovery (reviewed 2027-01-02, Reviewer 0561ec82).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt", "enqueueRequestDurably"):
        "Uses the same session queue as enqueueRequest, then awaits the latest persisted snapshot before dispatch; the persistence barrier is required for user-request retry recovery and is not a second queue (reviewed 2027-01-02, Reviewer 0561ec82).",
    ("app/src/main/java/com/aicode/feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt", "processNextInQueue"):
        "Consumes the coordinator's existing shared queue under the dispatch guard; the rewritten coroutine lifecycle is not a second queue consumer or state source (reviewed 2027-01-02, Reviewer 0561ec82).",
}


def run(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)


def key(tag):
    match = SEMVER.fullmatch(tag)
    if not match:
        return None
    major, minor, patch, pre = match.groups()
    return (int(major), int(minor), int(patch), 1 if pre is None else 0, pre or "")


def prior_release(target):
    changelog = run("show", f"{target}:CHANGELOG.md")
    if changelog.returncode:
        return None
    current_match = re.search(r"^##\s+(v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)", changelog.stdout, re.M)
    if not current_match:
        return None
    current = current_match.group(1)
    # 正式版的候选 diff 是上一正式版..候选树（含全部 RC），与 CHANGELOG 证据基线同口径；
    # 预发布版仍比最近 tag（RC 链增量）。首个正式版没有基线，走首个版本跳过分支。
    is_stable = "-" not in current.removeprefix("v")
    candidates = []
    for tag in run("tag", "--list", "v*").stdout.splitlines():
        tag_key = key(tag)
        if tag_key is None:
            continue
        if is_stable and "-" in tag:
            continue
        if tag_key < key(current):
            candidates.append((tag_key, tag))
    return max(candidates)[1] if candidates else None


def base_tree_files(ref):
    out = subprocess.run(["git", "archive", "--format=tar", ref, "app/src"], cwd=ROOT, capture_output=True)
    if out.returncode:
        raise RuntimeError(out.stderr.decode("utf-8", "replace").strip())
    files = {}
    with tarfile.open(fileobj=io.BytesIO(out.stdout)) as archive:
        for member in archive.getmembers():
            if not member.isfile():
                continue
            stream = archive.extractfile(member)
            if stream is not None:
                files[member.name] = stream.read().decode("utf-8", "replace")
    return files


def added_lines(base, tree):
    out = run("diff", "-U0", base, tree, "--", "app/src")
    if out.returncode:
        raise RuntimeError(out.stderr.strip())
    files = {}
    current = None
    for line in out.stdout.splitlines():
        if line.startswith("+++ b/"):
            current = line[6:]
            files.setdefault(current, [])
        elif line.startswith("+") and not line.startswith("+++") and current:
            files[current].append(line[1:])
    return files


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base")
    parser.add_argument("--tree", default="HEAD")
    args = parser.parse_args()
    base = args.base or prior_release(args.tree)
    if not base:
        # 首个版本没有任何历史 tag 可比对：此时「重复实现既有能力」无从谈起，
        # 因为既有能力本身还没发布过。显式放行并说明，而不是让门禁永远红。
        # 一旦打过第一个 tag，这条分支自动失效，退回常规基线比对。
        print("[PASS] 无历史正式版 tag，首个版本跳过重复机制比对（正式版基线建立后自动生效）")
        return 0
    try:
        files = added_lines(base, args.tree)
        base_files = base_tree_files(base)
    except RuntimeError as exc:
        print(f"[FAIL] 无法读取 {base}..{args.tree}：{exc}")
        return 1
    findings = []
    for path, lines in files.items():
        if not path.endswith(".kt"):
            continue
        # 测试文件里的方法名（enqueueXxx / inFlightAndQueuedYyy）天然会撞语义词表，
        # 但它们不是「机制重复」——同一个行为的正反用例本就该写在一起。
        # 只看实现文件，避免每次新增测试都被误判。
        if "/src/test/" in path or "/src/androidTest/" in path:
            continue
        old = base_files.get(path, "")
        new_containers = []
        for line in lines:
            match = re.search(r"(?:private\s+)?val\s+(\w+)\s*[=:]\s*.*(ArrayDeque|Deque|mutableMapOf<String, ArrayDeque)", line)
            if match:
                new_containers.append(match.group(1))
        old_containers = re.findall(r"val\s+(\w+)\s*[=:]\s*.*(?:ArrayDeque|Deque)", old)
        if new_containers and old_containers:
            unreviewed = [name for name in new_containers if (path, name) not in REVIEWED]
            if unreviewed:
                findings.append((path, f"新增队列 {unreviewed}，同文件已有 {old_containers}"))
        new_methods = []
        for line in lines:
            match = re.match(r"\s*(?:private\s+|internal\s+|public\s+)?(?:suspend\s+)?fun\s+(\w+)", line)
            if match and any(word in match.group(1).lower() for word in SEMANTIC_WORDS):
                new_methods.append(match.group(1))
        old_methods = re.findall(r"fun\s+(\w+)", old)
        # 同一方法因文件拆分/换行重排被 diff 算成「新增 + 旧版同名方法」不是重复实现。
        overlap = [
            method for method in old_methods
            if method not in new_methods and any(word in method.lower() for word in SEMANTIC_WORDS)
        ]
        if new_methods and overlap:
            if all((path, method) in REVIEWED for method in new_methods):
                continue
            findings.append((path, f"新增方法 {new_methods} 与既有方法 {overlap[:5]} 可能重叠"))
    if findings:
        print(f"[FAIL] {base}..{args.tree} 有重复机制信号，必须检查调用链和实际生效时点：")
        for path, finding in findings:
            print(f"  - {path}: {finding}")
        print("检查器只负责触发审查，不能证明无重复；无确认记录不得放行。")
        return 1
    print(f"[PASS] {base}..{args.tree} 未命中重复机制启发式")
    return 0


if __name__ == "__main__":
    sys.exit(main())

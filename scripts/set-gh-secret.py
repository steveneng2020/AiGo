#!/usr/bin/env python3
"""通过 GitHub API 写入 Actions Secret。

为什么用 API 而不是网页：GitHub 网页的 Secret 输入框是 textarea，
粘贴超长单行 base64 会被截断（实测 5832 字符被截到 5000），
而 API 直接提交加密后的密文，没有长度上限问题。

用法：
    python3 scripts/set-gh-secret.py <SECRET_NAME> <VALUE_FILE>

SECRET_NAME  要创建的 secret 名
VALUE_FILE   存放 secret 明文值的文件路径

token 从 git 凭据 helper 读取，不接受命令行传入，避免进 shell history。
"""

import base64
import json
import subprocess
import sys
import urllib.error
import urllib.request

import nacl.secret
import nacl.utils
from nacl import encoding
from nacl.public import PublicKey, SealedBox

REPO = "steveneng2020/AiGo"
API = f"https://api.github.com/repos/{REPO}/actions/secrets"


def get_token() -> str:
    """从 git 凭据 helper 拿 token。"""
    out = subprocess.run(
        ["/root/.aicode/git-credential-aicode", "get"],
        input="protocol=https\nhost=github.com\n\n",
        capture_output=True,
        text=True,
        check=True,
    ).stdout
    for line in out.splitlines():
        if line.startswith("password="):
            return line[len("password="):]
    raise SystemExit("凭据 helper 未返回 password")


def api(path: str, token: str, method: str = "GET", body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(
        path,
        data=data,
        method=method,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "Content-Type": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    name, value_file = sys.argv[1], sys.argv[2]

    with open(value_file, "rb") as f:
        value = f.read()
    # 去掉尾部换行：secret 值不该带换行（base64 尤其如此）
    value = value.rstrip(b"\n")

    token = get_token()

    status, pk = api(f"{API}/public-key", token)
    if status != 200:
        print(f"获取 public key 失败：HTTP {status}\n{pk}")
        return 1

    box = SealedBox(PublicKey(pk["key"].encode(), encoder=encoding.Base64Encoder))
    encrypted = base64.b64encode(box.encrypt(value)).decode()

    status, resp = api(
        f"{API}/{name}",
        token,
        method="PUT",
        body={"encrypted_value": encrypted, "key_id": pk["key_id"]},
    )
    if status in (201, 204):
        print(f"[OK] {name} 已写入（{len(value)} 字节明文）")
        return 0
    print(f"[FAIL] {name}: HTTP {status}\n{resp}")
    return 1


if __name__ == "__main__":
    sys.exit(main())

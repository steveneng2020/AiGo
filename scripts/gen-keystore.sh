#!/bin/sh
# 生成 AiGo 的发版签名 keystore，并把 GitHub Actions 需要的 4 个 Secret 值准备好。
#
# 用法（在 AiCode 终端里跑）：
#   sh scripts/gen-keystore.sh
#
# 口令由你交互输入，不回显、不写入任何日志、不经过 AI。
# keystore 默认落在 app/aigo.jks（该路径已被 .gitignore 忽略）；若在容器里跑
# 而仓库在宿主上，可用 AIGO_KS_DIR=<目录> 指定输出位置。
#
# 脚本做四件事：
#   1. 生成 aigo.jks（RSA 4096，有效期 10000 天）
#   2. 立即回读校验，确认口令与别名正确
#   3. 生成单行 base64（AIGO_KEYSTORE_BASE64 的值）
#   4. 把 4 个 Secret 的值写到临时文件，供你复制到 GitHub，之后可删
#
# 幂等性：目标文件已存在时直接退出，不覆盖。覆盖 keystore 等于换了签名，
# 已发布的包就再也无法覆盖升级。

set -eu

ALIAS="aigo"
VALIDITY=10000
KEYSIZE=4096

# ---- 定位输出目录 ----
# 优先 AIGO_KS_DIR，其次仓库根的 app/，都找不到就用当前目录。
if [ -n "${AIGO_KS_DIR:-}" ]; then
  OUT_DIR="$AIGO_KS_DIR"
elif [ -d app ] && [ -f app/build.gradle.kts ]; then
  OUT_DIR="app"
else
  OUT_DIR="."
fi
mkdir -p "$OUT_DIR"
KS="$OUT_DIR/aigo.jks"

echo "== AiGo keystore 生成 =="
echo "输出位置：$KS"
echo

if [ -e "$KS" ]; then
  echo "!! $KS 已存在，脚本不会覆盖。" >&2
  echo "   覆盖等于更换签名，已发布的包将无法覆盖升级。" >&2
  echo "   确需重新生成：先自行备份并删除该文件，再重跑本脚本。" >&2
  exit 1
fi

# ---- 交互读口令（不回显）----
printf '设置 keystore 口令（输入不回显）: '
stty -echo 2>/dev/null || true
IFS= read -r STOREPASS
stty echo 2>/dev/null || true
echo
printf '再输入一次确认: '
stty -echo 2>/dev/null || true
IFS= read -r STOREPASS2
stty echo 2>/dev/null || true
echo

if [ -z "$STOREPASS" ]; then
  echo "口令不能为空。" >&2
  exit 1
fi
if [ "$STOREPASS" != "$STOREPASS2" ]; then
  echo "两次输入不一致。" >&2
  exit 1
fi
if [ "${#STOREPASS}" -lt 6 ]; then
  echo "!! 口令短于 6 位，keytool 会拒绝。建议至少 16 位。" >&2
  exit 1
fi

# ---- 生成 ----
# 用 -storepass/-keypass 从变量传入而不是命令行参数之外的交互，
# 是为了让下面的回读校验也能复用同一口令，避免二次输入。
# 注意：口令仍在进程环境里短暂存在，这是 keytool 的固有行为。
echo "正在生成 RSA ${KEYSIZE} 密钥（可能耗时几秒）…"
if ! keytool -genkeypair \
      -keystore "$KS" \
      -alias "$ALIAS" \
      -keyalg RSA -keysize "$KEYSIZE" -validity "$VALIDITY" \
      -storepass "$STOREPASS" \
      -keypass "$STOREPASS" \
      -dname "CN=AiGo, OU=AiGo, O=AiGo, L=Beijing, ST=Beijing, C=CN" >/dev/null 2>&1; then
  echo "keytool 生成失败。常见原因：" >&2
  echo "  - 口令过短（少于 6 位）" >&2
  echo "  - 目标目录不可写" >&2
  echo "  - 已存在同名 alias 的 keystore（本脚本已排除）" >&2
  exit 1
fi
chmod 600 "$KS"

# ---- 回读校验 ----
echo
echo "== 校验 =="
INFO=$(keytool -list -v -keystore "$KS" -storepass "$STOREPASS" 2>/dev/null) || {
  echo "!! 回读失败：口令与刚写入的不一致，keystore 可能损坏。" >&2
  exit 1
}
echo "$INFO" | grep -E "^(Alias name|Owner|Valid from|Signature algorithm name|Subject Public Key Algorithm)" | sed 's/^/  /'

case "$INFO" in
  *"Alias name: $ALIAS"*) ;;
  *) echo "!! 未找到别名 $ALIAS" >&2; exit 1 ;;
esac
case "$INFO" in
  *"SHA384withRSA"*) ;;
  *) echo "!! 预期签名算法 SHA384withRSA（RSA 4096），实际不符" >&2; exit 1 ;;
esac
echo "  别名与算法均正确。"

# ---- base64（单行）----
SECRETS_FILE="/tmp/aigo-secrets.txt"
B64_FILE="/tmp/aigo-keystore.b64"

if command -v base64 >/dev/null 2>&1; then
  # -w 0 是 GNU；BSD/macOS 的 base64 不接受 -w，但本身就不换行，回退即可。
  if ! base64 -w 0 "$KS" > "$B64_FILE" 2>/dev/null; then
    base64 "$KS" | tr -d '\n' > "$B64_FILE"
  fi
else
  # 没有 base64 命令时用 openssl（busybox 环境常见）
  openssl base64 -A -in "$KS" > "$B64_FILE"
fi

# 去掉可能残留的换行，确认单行
tr -d '\n\r' < "$B64_FILE" > "$B64_FILE.tmp" && mv "$B64_FILE.tmp" "$B64_FILE"

# 往返校验：base64 解回来必须与源文件逐字节一致
if command -v base64 >/dev/null 2>&1; then
  if base64 -d "$B64_FILE" 2>/dev/null | cmp -s - "$KS"; then
    echo "  base64 往返校验通过。"
  else
    echo "!! base64 往返校验失败，不要使用这个值。" >&2
    exit 1
  fi
fi

# ---- 写 Secret 清单 ----
{
  echo "AIGO_KEYSTORE_BASE64"
  echo "  -> 见 $B64_FILE（单行，$(wc -c < "$B64_FILE") 字节）"
  echo
  echo "AIGO_KEYSTORE_PASSWORD"
  echo "  -> 你刚才输入的口令（脚本不留存明文，请自己记住）"
  echo
  echo "AIGO_KEY_ALIAS"
  echo "  -> $ALIAS"
  echo
  echo "AIGO_KEY_PASSWORD"
  echo "  -> 与 AIGO_KEYSTORE_PASSWORD 相同（本脚本用了同一个口令）"
} > "$SECRETS_FILE"

echo
echo "== 完成 =="
echo "keystore : $KS"
echo "base64   : $B64_FILE"
echo "Secret 清单: $SECRETS_FILE"
echo
echo "下一步："
echo "  1) 立即备份 $KS 到仓库之外（U 盘 / 密码管理器 / 私有云）。"
echo "     丢了只能换包名或让所有用户卸载重装。"
echo "  2) 复制 $B64_FILE 的**全部内容**（单行，不要带换行）"
echo "     到 GitHub → Settings → Secrets and variables → Actions，"
echo "     新建 secret 名为 AIGO_KEYSTORE_BASE64。"
echo "  3) 依次添加 AIGO_KEYSTORE_PASSWORD / AIGO_KEY_ALIAS / AIGO_KEY_PASSWORD。"
echo "  4) 配完删掉 $B64_FILE 与 $SECRETS_FILE："
echo "     rm -f $B64_FILE $SECRETS_FILE"

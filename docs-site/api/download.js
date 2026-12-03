// 「下载 APK」直链端点：302 到最新正式版 Release 的 universal APK。
//
// 资产名格式 AiGo-universal-<versionName>-vc<versionCode>-<YYYYMMDD>.apk，
// 由 .github/workflows/android-release.yml 的 Rename APK 步骤决定。
// 其中 versionCode 与日期是变量，无法用固定字符串拼出，因此这里改为
// 列出 Release 资产后按 `AiGo-universal-` 前缀挑选——改名时本文件不用跟着改，
// 只要前缀仍然一致。
const REPO = 'steveneng2020/AiGo'
const ASSET_PREFIX = 'AiGo-universal-'
const LATEST_PAGE = `https://github.com/${REPO}/releases/latest`
// 国内直连 GitHub 下载资产常常龟速，默认套一层 gh-proxy 镜像；镜像探测不通（下线/故障）时退回 GitHub 原链。
const MIRROR_PREFIX = 'https://v6.gh-proxy.org/'
const UA = 'aicode-docs-download'
// 单次外部请求上限，避免跨境慢链路把函数拖到平台超时。
const TIMEOUT_MS = 5000

function request(url, method = 'GET') {
  return fetch(url, {
    method,
    redirect: 'manual',
    headers: { 'user-agent': UA },
    signal: AbortSignal.timeout(TIMEOUT_MS),
  })
}

async function reachable(url) {
  try {
    return (await request(url, 'HEAD')).status < 400
  } catch {
    return false
  }
}

async function resolveApkUrl() {
  // 不走 GitHub API：未认证接口按 IP 限流 60 次/小时，而 Vercel 的出口 IP 是多项目共享的。
  // /releases/latest 会 302 到 /releases/tag/<tag>，从 Location 取版本号即可，且 latest 天然跳过 pre-release。
  const page = await request(LATEST_PAGE)
  const tag = page.headers.get('location')?.match(/\/releases\/tag\/([^/?#]+)$/)?.[1]
  if (!tag) return null

  const asset = await findUniversalAsset(tag)
  if (!asset) return null
  const githubUrl = `https://github.com/${REPO}/releases/download/${tag}/${encodeURIComponent(asset)}`
  if (await reachable(MIRROR_PREFIX + githubUrl)) return MIRROR_PREFIX + githubUrl
  return (await reachable(githubUrl)) ? githubUrl : null
}

// 从 Release 页面解析资产文件名。
// 不走 API：未认证的 API 按 IP 限流，与上面对 /releases/latest 的处理保持一致。
// expanded_assets 页面即 Release 的「Assets」列表（tag 页默认折叠，展开后才含文件名）。
async function findUniversalAsset(tag) {
  const page = await request(`https://github.com/${REPO}/releases/expanded_assets/${tag}`)
  if (page.status >= 400) return null
  const html = await page.text()
  const names = [...html.matchAll(/\/([^/"]+\.apk)(?:[?"#]|$)/g)].map((m) => m[1])
  const hit = names.find((name) => name.startsWith(ASSET_PREFIX))
  return hit ?? null
}

export default async function handler(req, res) {
  let url = null
  try {
    url = await resolveApkUrl()
  } catch {
    url = null
  }

  const cacheControl = url
    ? 'public, s-maxage=1800, stale-while-revalidate=86400'
    : 'no-store'
  res.writeHead(302, {
    Location: url || LATEST_PAGE,
    'Cache-Control': cacheControl,
  })
  res.end()
}

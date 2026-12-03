import DefaultTheme from 'vitepress/theme'
import MarkdownActions from './components/MarkdownActions.vue'
import TranslationBanner from './components/TranslationBanner.vue'
import BilibiliEmbed from './components/BilibiliEmbed.vue'
import { h } from 'vue'
import type { App } from 'vue'

export default {
  extends: DefaultTheme,
  Layout() {
    return h(DefaultTheme.Layout, null, {
      'home-hero-before': () => h(TranslationBanner),
      'aside-outline-before': () => h(MarkdownActions, { mode: 'aside' }),
      'doc-before': () => [h(TranslationBanner), h(MarkdownActions, { mode: 'doc' })]
    })
  },
  enhanceApp({ app }: { app: App }) {
    app.component('BilibiliEmbed', BilibiliEmbed)
    // 这里原本调用 @vercel/analytics 的 inject()。
    // 已移除：一是本项目部署在 GitHub Pages，该埋点只在 Vercel 上工作；
    // 二是隐私政策明确写着「不内置统计、埋点、广告」，网页端同样应当一致。
  }
}

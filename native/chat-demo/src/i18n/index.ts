import type { Locale } from './locales.js'
import traditional from './locales/zh-Hant.json' with { type: 'json' }
import ja from './locales/ja.json' with { type: 'json' }
import vi from './locales/vi.json' with { type: 'json' }
import id from './locales/id.json' with { type: 'json' }
import es from './locales/es.json' with { type: 'json' }
import pt from './locales/pt.json' with { type: 'json' }
import fr from './locales/fr.json' with { type: 'json' }
import de from './locales/de.json' with { type: 'json' }
import ko from './locales/ko.json' with { type: 'json' }
import th from './locales/th.json' with { type: 'json' }
import { useSettings } from '../services/settings.js'
import { en } from './en.js'
import { zh } from './zh.js'

export type TranslationKey = keyof typeof zh
export type TranslationParams = Record<string, string | number>
export type TranslationMessage = { key: TranslationKey; params?: TranslationParams }
/** 带文字链接的提示：link 跟在正文后，在新窗口打开；type 为 error 时前面带错误图标 */
export type LinkedMessage = TranslationMessage & {
  type?: 'error'
  link?: { key: TranslationKey; href: string }
}

export const isTranslationKey = (key: unknown): key is TranslationKey =>
  typeof key === 'string' && Object.hasOwn(zh, key)

const createTranslate =
  (messages: Record<TranslationKey, string>) =>
  (key: TranslationKey, params?: TranslationParams): string =>
    messages[key].replace(/\{(\w+)\}/g, (placeholder, name: string) => {
      const value = params?.[name]
      return typeof value === 'string' || typeof value === 'number' ? String(value) : placeholder
    })

const translators = {
  'zh-CN': createTranslate(zh),
  'en-US': createTranslate(en),
  'zh-Hant': createTranslate(traditional),
  ja: createTranslate(ja),
  vi: createTranslate(vi),
  id: createTranslate(id),
  es: createTranslate(es),
  pt: createTranslate(pt),
  fr: createTranslate(fr),
  de: createTranslate(de),
  ko: createTranslate(ko),
  th: createTranslate(th),
} satisfies Record<Locale, ReturnType<typeof createTranslate>>

/** 组件订阅语言变化；普通函数在调用时读取当前语言。 */
export const useTranslate = () => useSettings((state) => translators[state.locale])

export const translate = (key: TranslationKey, params?: TranslationParams): string =>
  translators[useSettings.getState().locale](key, params)

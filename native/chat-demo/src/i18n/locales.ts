export const supportedLocales = ['zh-CN', 'zh-Hant', 'en-US', 'ja', 'vi', 'id', 'es', 'pt', 'fr', 'de', 'ko', 'th'] as const
export type Locale = typeof supportedLocales[number]

export function resolveLocale(tag: string): Locale {
  try {
    const locale = new Intl.Locale(tag.replaceAll('_', '-'))
    if (locale.language === 'zh') {
      return locale.maximize().script === 'Hant' ? 'zh-Hant' : 'zh-CN'
    }
    return supportedLocales.find(item => item === locale.language) ?? 'en-US'
  } catch {
    return 'en-US'
  }
}

/**
 * Stands in for Interline's `services/translation/contract`, which normally
 * RPCs to the extension's background worker through @webext-core/proxy-service.
 *
 * The page translator only uses this surface for 通读全文 (`summarizePage`), a
 * whole-page overview that anchors pronoun and terminology choices across
 * batches. Returning '' is the documented "no overview" answer — never an
 * error — so the page still translates. The per-batch work goes through
 * ./transport.js, which is where the on-device engine is actually called.
 */

export const TRANSLATION_SERVICE_KEY = 'TranslationService';

export function getTranslationService() {
  return {
    async translate() {
      // Single-string lookups belong to the selection UI, which this build has
      // no equivalent of (the app has its own 划词 flow).
      throw new Error('single translation is not wired to the on-device engine');
    },
    async detectLang() {
      return 'auto';
    },
    async summarizePage() {
      return '';
    },
    async validateProvider() {
      return { ok: false, error: 'translation runs on the device' };
    },
  };
}

// A single visible version of each paragraph, falling back to its source until translated.
export function installSingleReading(win, mode) {
    win.document.getElementById('parallel-page-layout')?.remove();
    win.applyVisibility = (source, translation) => {
        const translated = mode === 'translation' && !!translation?.textContent &&
            !translation.classList.contains('tr-loading') && !translation.classList.contains('tr-error');
        source.classList.toggle('tr-hidden', translated);
        if (translation) translation.style.display = mode === 'translation' ? '' : 'none';
    };
}

// Chapter-local layout for original text followed by its translation.
export const parallelPageStyles = `#content .tr-block{orphans:2;widows:2;white-space:pre-line}
                #content :is(p,div)[data-pid]:lang(en):not([align]):not(:has(br,code,img)):not(:is(pre,blockquote,figure,li,td,th,nav) *){
                  orphans:2;widows:2}`;

export function installParallelReading(win, paginated) {
    if (paginated && !win.document.getElementById('parallel-page-layout')) {
        const style = win.document.createElement('style');
        style.id = 'parallel-page-layout';
        style.textContent = parallelPageStyles;
        win.document.head.append(style);
    }
    win.applyVisibility = (source, translation) => {
        source.classList.remove('tr-hidden');
        if (translation) translation.style.display = '';
    };
}

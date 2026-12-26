(function (token, language, bilingual) {
    'use strict';
    window.__viaxPageTranslation?.restore();
    const records = [];
    const queue = [];
    const seen = new WeakSet();
    let running = false;
    let stopped = false;
    let failures = 0;
    const excluded = 'script,style,noscript,textarea,input,select,code,pre,svg,math,[contenteditable],.notranslate,[translate="no"],[data-via-original]';

    function next() {
        if (stopped || running || !queue.length) return;
        const request = queue.shift();
        running = true;
        window.ViaTranslation.translate(token, request.id, request.text, language);
    }
    function collect(root) {
        if (stopped) return;
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        let node = root.nodeType === Node.TEXT_NODE ? root : walker.nextNode();
        while (node) {
            const parent = node.parentElement;
            const block = parent?.closest('p,li,h1,h2,h3,h4,h5,h6,blockquote,figcaption,td,th,dt,dd');
            const source = bilingual ? block : node;
            const text = source?.textContent || '';
            if (source && !seen.has(source) && parent && !parent.closest(excluded) && text.trim().length > 2) {
                seen.add(source);
                const record = { node: source, original: text, output: null, annotation: null, results: [], pieces: 0 };
                records.push(record);
                const pieces = text.match(/[\s\S]{1,3500}/g) || [];
                record.pieces = pieces.length;
                pieces.forEach((piece, index) => {
                    const id = requests.length;
                    requests.push({ record, index });
                    queue.push({ id, text: piece });
                });
            }
            node = walker.nextNode();
        }
        next();
    }
    const requests = [];
    const observer = new MutationObserver((changes) => {
        for (const change of changes) {
            for (const node of change.addedNodes) collect(node);
        }
    });
    const state = {
        receive(secret, id, result) {
            if (stopped || secret !== token || !running || !requests[id]) return;
            running = false;
            const { record, index } = requests[id];
            record.results[index] = result;
            failures = result === null ? failures + 1 : 0;
            if (record.results.filter((value) => value !== undefined).length === record.pieces && record.node.isConnected &&
                record.node.textContent === record.original) {
                const text = record.results.every((value) => value !== null) ? record.results.join('') : record.original;
                if (text !== record.original) {
                    if (bilingual) {
                        const translation = document.createElement('span');
                        translation.dataset.viaOriginal = '';
                        translation.setAttribute('translate', 'no');
                        translation.className = 'notranslate';
                        translation.style.cssText = 'display:block;margin:.35em 0';
                        translation.textContent = text;
                        record.node.appendChild(translation);
                        record.annotation = translation;
                    } else {
                        record.output = text;
                        record.node.textContent = text;
                    }
                }
            }
            if (failures >= 5) {
                stopped = true;
                observer.disconnect();
                window.ViaTranslation.fallback(token);
            } else next();
        },
        restore() {
            stopped = true;
            observer.disconnect();
            queue.length = 0;
            for (const record of records) {
                record.annotation?.remove();
                if (record.output !== null && record.node.textContent === record.output) record.node.textContent = record.original;
            }
        },
    };
    window.__viaxPageTranslation = state;
    collect(document.body || document.documentElement);
    observer.observe(document.body || document.documentElement, { childList: true, subtree: true });
});

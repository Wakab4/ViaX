(function registerDomFilters(api) {
    'use strict';
    const { add, observe, match, method, apply } = api;
    const select = (selector, root = document) => [...root.querySelectorAll(selector)];
    function set(el, name, v) {
        if (el.getAttribute(name) !== v) el.setAttribute(name, v);
    }
    function safeAttr(name, value) {
        return !/^on|^srcdoc$|^nonce$/i.test(name) && !/^\s*javascript:/i.test(value);
    }
    function schedule(fn, options = '') {
        if (!options || options.includes('stay')) return observe(fn);
        if (options.includes('asap') || document.readyState === 'complete') fn();
        if (document.readyState !== 'complete') apply(api.listen, window, ['load', fn, { once: true }]);
    }
    add('remove-attr', (names, selector, options) => {
        const attributes = names.split('|').filter(Boolean);
        schedule(() => {
            for (const name of attributes)
                for (const el of select(selector || '[' + CSS.escape(name) + ']')) el.removeAttribute(name);
        }, options);
    });
    add('remove-class', (names, selector, options) => {
        const classes = names.split('|').filter(Boolean);
        schedule(() => {
            for (const name of classes)
                for (const el of select(selector || '.' + CSS.escape(name)))
                    if (el.classList.contains(name)) el.classList.remove(name);
        }, options);
    });
    for (const trusted of [false, true])
        add((trusted ? 'trusted-' : '') + 'set-attr', (selector, name, v = '') => {
            if (!safeAttr(name, v)) return;
            const copy = v.match(/^\[([^\]]+)\]$/);
            if (!trusted && !copy && !/^(?:|true|false|\d{1,5})$/.test(v)) return;
            observe(() => {
                for (const el of select(selector)) {
                    const value = copy ? el.getAttribute(copy[1]) : v;
                    if (value !== null && safeAttr(name, value)) set(el, name, value);
                }
            });
        });
    const edits = [];
    let observingText = false;
    function editNode(node) {
        for (const e of edits) {
            const all = [];
            if (node.nodeType === 1 || node.nodeType === 3 || node.nodeType === 8) all.push(node);
            if (node.querySelectorAll && e.name[0] !== '#') {
                const selected = e.name === '*' || e.name.startsWith('/') ? '*' : CSS.escape(e.name);
                for (const el of node.querySelectorAll(selected)) all.push(el);
            } else if (node.hasChildNodes?.() && (e.name === '#text' || e.name === '#comment')) {
                const walker = document.createTreeWalker(
                    node,
                    e.name === '#text' ? NodeFilter.SHOW_TEXT : NodeFilter.SHOW_COMMENT
                );
                for (let el = walker.nextNode(); el; el = walker.nextNode()) all.push(el);
            }
            for (const n of all) {
                if (!e.nodeMatches(n.nodeName.toLowerCase())) continue;
                if (e.parent && !n.parentElement?.matches(e.parent)) continue;
                const old = n.textContent;
                if (!old || !e.test(old)) continue;
                const next = e.change(old);
                if (next !== old) n.textContent = next;
            }
        }
    }
    function textRule(name, search, parent, change) {
        const nodeMatches = name.startsWith('/')
            ? match(name)
            : (n) => name === '*' || n === name.toLowerCase();
        edits.push({ name, nodeMatches, test: match(search), parent, change });
        if (observingText) {
            editNode(document);
            return;
        }
        observingText = true;
        for (const op of ['appendChild', 'insertBefore', 'replaceChild'])
            method('Node.prototype.' + op, (_fn, _self, args, fwd) => {
                if (args[0]) editNode(args[0]);
                return fwd();
            });
        for (const op of ['append', 'prepend', 'replaceChildren'])
            method('Element.prototype.' + op, (_fn, _self, args, fwd) => {
                for (const n of args) if (n instanceof Node) editNode(n);
                return fwd();
            });
        new MutationObserver((mutations) => {
            for (const m of mutations) {
                if (m.type === 'characterData') {
                    if (m.target.parentElement) editNode(m.target.parentElement);
                    editNode(m.target);
                } else
                    for (const n of m.addedNodes) {
                        editNode(n);
                        if (n.nodeType === 3 && n.parentElement) editNode(n.parentElement);
                    }
            }
        }).observe(document, { childList: true, subtree: true, characterData: true });
        editNode(document);
    }
    add('remove-node-text', (name, search, parent) => textRule(name, search, parent, () => ''));
    add('trusted-replace-node-text', (name, search, pattern, replacement = '') => {
        const re = api.regexp(pattern);
        textRule(name, search, '', (text) => text.replace(re, replacement));
    });
    add('prevent-innerHTML', (selector, pattern = '', replacement) => {
        const proto = Element.prototype,
            desc = api.descriptor(proto, 'innerHTML'),
            matches = match(pattern);
        if (!desc?.set || !desc.configurable) return;
        api.define(proto, 'innerHTML', {
            ...desc,
            set(value) {
                if ((!selector || this.matches(selector)) && matches(value)) {
                    if (replacement == null) return;
                    value = String(value).replace(api.regexp(pattern), replacement);
                }
                return desc.set.call(this, value);
            },
        });
    });
    const blockedElements = [];
    let trapAttributes = false;
    const sources = {
        script: ['HTMLScriptElement', 'src', 'data:application/javascript,'],
        iframe: ['HTMLIFrameElement', 'src', 'about:blank'],
        img: ['HTMLImageElement', 'src', 'data:image/gif;base64,R0lGODlhAQABAAD/ACwAAAAAAQABAAACADs='],
        link: ['HTMLLinkElement', 'href', 'data:text/css,'],
    };
    add('prevent-element-src-loading', (name, pattern = '') => {
        const spec = sources[name];
        if (!spec) return;
        const matches = match(pattern);
        blockedElements.push({ name, attr: spec[1], matches, local: spec[2] });
        const proto = window[spec[0]]?.prototype,
            desc = proto && api.descriptor(proto, spec[1]);
        if (desc?.set && desc.configurable)
            api.define(proto, spec[1], {
                ...desc,
                set(value) {
                    return desc.set.call(this, matches(value) ? spec[2] : value);
                },
            });
        if (!trapAttributes) {
            trapAttributes = true;
            method('Element.prototype.setAttribute', (fn, el, args, forward) => {
                const block = blockedElements.find(
                    (e) =>
                        el.localName === e.name &&
                        String(args[0]).toLowerCase() === e.attr &&
                        e.matches(args[1])
                );
                return block ? apply(fn, el, [args[0], block.local]) : forward();
            });
        }
    });
    function parts(text, separator) {
        const pieces = [];
        let start = 0,
            level = 0,
            quote = '',
            escaped = false;
        for (let i = 0; i < text.length; i++) {
            const c = text[i];
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c === '\\') {
                escaped = true;
                continue;
            }
            if (quote) {
                if (c === quote) quote = '';
                continue;
            }
            if (c === '"' || c === "'") {
                quote = c;
                continue;
            }
            if (c === '[' || c === '(') level++;
            else if (c === ']' || c === ')') level--;
            else if (level === 0 && text.startsWith(separator, i)) {
                pieces.push(text.slice(start, i).trim());
                i += separator.length - 1;
                start = i + 1;
            }
        }
        pieces.push(text.slice(start).trim());
        return pieces.filter(Boolean);
    }
    function deep(selector) {
        let roots = [document];
        const chain = parts(selector, '>>>');
        for (const [i, part] of chain.entries()) {
            const nodes = [];
            for (const root of roots) {
                if (part.startsWith('xpath(') && part.endsWith(')')) {
                    const contexts =
                        root instanceof ShadowRoot ? [...root.children] : [root.documentElement || root];
                    for (const context of contexts) {
                        const result = document.evaluate(
                            part.slice(6, -1),
                            context,
                            null,
                            XPathResult.ORDERED_NODE_SNAPSHOT_TYPE,
                            null
                        );
                        for (let k = 0; k < result.snapshotLength; k++) {
                            const n = result.snapshotItem(k);
                            if (n instanceof Element && n.getRootNode() === root) nodes.push(n);
                        }
                    }
                } else nodes.push(...select(part, root));
            }
            if (i === chain.length - 1) return nodes;
            roots = nodes.map((n) => n.shadowRoot).filter(Boolean);
        }
        return [];
    }
    function extraAllowed(raw, el) {
        if (!raw) return true;
        for (const part of raw.split(/,\s*(?=!?(?:cookie|localStorage|containsText):)/)) {
            const m = /^(!?)(cookie|localStorage|containsText|clickType):([\s\S]*)$/.exec(part.trim());
            if (!m) return false;
            let ok;
            if (m[2] === 'cookie') ok = match(m[3])(document.cookie);
            else if (m[2] === 'localStorage')
                ok = Object.keys(localStorage).some((k) => match(m[3])(k + '=' + localStorage.getItem(k)));
            else if (m[2] === 'clickType') ok = m[3] === 'native';
            else ok = match(m[3])(el.textContent || '');
            if (ok === !!m[1]) return false;
        }
        return true;
    }
    add('trusted-click-element', (selectors, extra = '', delay = '0', reload = '', timeout = '10') => {
        const steps = parts(selectors, ',');
        let index = 0,
            stop = () => {};
        for (const step of steps)
            for (const part of parts(step, '>>>')) {
                if (part.startsWith('xpath(') && part.endsWith(')'))
                    document.createExpression(part.slice(6, -1), null);
                else document.createDocumentFragment().querySelector(part);
            }
        function click() {
            if (index >= steps.length) return;
            const el = deep(steps[index]).find(
                (node) => typeof node.click === 'function' && extraAllowed(extra, node)
            );
            if (!el) return;
            index++;
            el.click();
            if (index === steps.length) {
                stop();
                if (/^reloadAfterClick(?::\d+)?$/.test(reload))
                    api.timeout(() => location.reload(), Number(reload.split(':')[1]) || 0);
            } else api.timeout(click, 0);
        }
        api.timeout(
            () => {
                stop = observe(click);
                if (index === steps.length) stop();
                else api.timeout(stop, Math.max(1, Math.min(60, Number(timeout) || 10)) * 1000);
            },
            Math.max(0, Number(delay) || 0)
        );
    });
    add('trusted-create-element', (parent, name, attributes = '', text = '', cleanup = '0') => {
        if (!/^[a-z][\w-]*$/i.test(name) || /^(?:script|base|object|embed|meta)$/i.test(name)) return;
        let created = false,
            stop = () => {};
        function insert() {
            const root = document.querySelector(parent);
            if (created || !root) return;
            const element = document.createElement(name);
            for (const m of attributes.matchAll(/([\w:-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s]+)))?/g)) {
                const v = m[2] ?? m[3] ?? m[4] ?? '';
                if (safeAttr(m[1], v)) element.setAttribute(m[1], v);
            }
            element.textContent = text;
            if (
                element.localName === 'link' &&
                !['stylesheet', 'icon', 'preconnect', 'dns-prefetch'].includes(element.rel)
            )
                return;
            created = true;
            root.appendChild(element);
            stop();
            if (Number(cleanup) > 0) api.timeout(() => element.remove(), Number(cleanup));
        }
        stop = observe(insert);
        if (created) stop();
    });
    add('trusted-dispatch-event', (name, target = 'document') => {
        let sent = false;
        const fire = () => {
            const el =
                target === 'window'
                    ? window
                    : target === 'document'
                      ? document
                      : document.querySelector(target);
            if (el && !sent) {
                sent = true;
                el.dispatchEvent(new Event(name, { bubbles: true }));
            }
        };
        method('EventTarget.prototype.addEventListener', (_fn, _el, args, fwd) => {
            const value = fwd();
            if (args[0] === name && !sent) api.timeout(fire, 0);
            return value;
        });
    });
    function sanitizedUrl(value) {
        try {
            const u = new URL(value, document.baseURI);
            return ['http:', 'https:'].includes(u.protocol) ? u.href : null;
        } catch (_) {
            return null;
        }
    }
    add('href-sanitizer', (selector, attribute = 'text', transform = '') => {
        observe(() => {
            for (const a of select(selector)) {
                if (!(a instanceof HTMLAnchorElement)) continue;
                let value;
                if (attribute[0] === '?') value = new URL(a.href).searchParams.get(attribute.slice(1));
                else if (attribute.startsWith('[') && attribute.endsWith(']'))
                    value = a.getAttribute(attribute.slice(1, -1));
                else value = a.textContent.trim();
                if (!value) continue;
                try {
                    if (transform === 'base64decode') value = atob(value);
                    else if (transform === 'decode-uri') value = decodeURIComponent(value);
                } catch (_) {
                    continue;
                }
                const target = sanitizedUrl(value);
                if (target && target !== a.href) a.href = target;
            }
        });
    });
    add('spoof-css', (selector, ...pairs) => {
        const map = new Map();
        for (let i = 0; i + 1 < pairs.length; i += 2) map.set(pairs[i], pairs[i + 1]);
        method('getComputedStyle', (_fn, _self, args, forward) => {
            const style = forward();
            if (!args[0]?.matches?.(selector)) return style;
            return new Proxy(style, {
                get(target, name) {
                    if (name === 'getPropertyValue')
                        return (k) => (map.has(k) ? map.get(k) : target.getPropertyValue(k));
                    const key =
                        typeof name === 'string' ? name.replace(/[A-Z]/g, (c) => '-' + c.toLowerCase()) : name;
                    if (map.has(key)) return map.get(key);
                    const v = Reflect.get(target, name, target);
                    return typeof v === 'function' ? v.bind(target) : v;
                },
            });
        });
        method('Element.prototype.getBoundingClientRect', (_fn, el, _args, forward) => {
            const rect = forward();
            if (!el.matches(selector)) return rect;
            const n = (k) =>
                map.has(k) && Number.isFinite(parseFloat(map.get(k))) ? parseFloat(map.get(k)) : rect[k];
            return new DOMRect(n('x'), n('y'), n('width'), n('height'));
        });
    });
    const shadows = [],
        roots = new Map();
    let shadowHook = false;
    function handleShadow(root) {
        for (const action of shadows) {
            if (action.host && !root.host.matches(action.host)) continue;
            if (action.css) {
                if (action.applied.has(root)) continue;
                const style = document.createElement('style');
                style.textContent = action.css;
                action.applied.add(root);
                root.appendChild(style);
            } else
                for (const el of select(action.selector, root)) {
                    if (action.remove) el.remove();
                    else if (el.style.getPropertyValue('display') !== 'none')
                        el.style.setProperty('display', 'none', 'important');
                }
        }
        for (const el of root.querySelectorAll('*')) if (el.shadowRoot) track(el.shadowRoot);
    }
    function track(root) {
        if (roots.has(root)) return;
        const observer = new MutationObserver(() => handleShadow(root));
        roots.set(root, observer);
        observer.observe(root, { childList: true, subtree: true });
        handleShadow(root);
    }
    function shadow(rule) {
        shadows.push(rule);
        if (!shadowHook) {
            shadowHook = true;
            method('Element.prototype.attachShadow', (_fn, _el, _args, fwd) => {
                const root = fwd();
                track(root);
                return root;
            });
            for (const el of document.querySelectorAll('*')) if (el.shadowRoot) track(el.shadowRoot);
        }
        for (const root of roots.keys()) handleShadow(root);
    }
    add('hide-in-shadow-dom', (selector, host) => shadow({ selector, host }));
    add('remove-in-shadow-dom', (selector, host) => shadow({ selector, host, remove: true }));
    add('inject-css-in-shadow-dom', (css, host) => {
        if (!/url\s*\(|@import/i.test(css)) shadow({ css, host, applied: new WeakSet() });
    });
});

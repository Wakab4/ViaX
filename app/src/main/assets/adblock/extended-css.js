(function registerExtendedCss(api) {
    'use strict';
    if (!api.plan.extended?.length) return;
    const computed = window.getComputedStyle.bind(window);
    const procedural = new Set([
        'contains',
        'has-text',
        '-abp-contains',
        'has',
        'if',
        '-abp-has',
        'if-not',
        'is',
        'where',
        'not',
        'matches-css',
        'matches-css-before',
        'matches-css-after',
        'matches-attr',
        'matches-property',
        'matches-path',
        'min-text-length',
        'upward',
        'nth-ancestor',
        'xpath',
        'others',
        'remove',
        'style',
        'remove-attr',
        'remove-class',
        'watch-attr',
    ]);
    const cache = new Map();
    function readGroup(text, start, open, close) {
        let depth = 1,
            quote = '',
            escaped = false,
            regex = false;
        for (let i = start + 1; i < text.length; i++) {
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
            if (regex) {
                if (c === '/') regex = false;
                continue;
            }
            if (c === '"' || c === "'") {
                quote = c;
                continue;
            }
            if (c === '/' && /[(=:\s,]/.test(text[i - 1] || '')) {
                regex = true;
                continue;
            }
            if (c === open) depth++;
            else if (c === close && --depth === 0) return i;
        }
        throw new SyntaxError('Unclosed selector');
    }
    function segments(selector) {
        if (cache.has(selector)) return cache.get(selector);
        const groups = [];
        let steps = [],
            ops = [],
            css = '',
            axis = ' ',
            started = false;
        function native() {
            if (css) {
                ops.push({ op: 'css', arg: css });
                css = '';
            }
        }
        function step() {
            native();
            if (ops.length) {
                steps.push({ axis, ops });
                ops = [];
                started = true;
            }
        }
        function group() {
            step();
            if (steps.length) groups.push(steps);
            steps = [];
            axis = ' ';
            started = false;
        }
        for (let i = 0; i < selector.length; ) {
            const c = selector[i];
            if (c === '\\') {
                css += selector.slice(i, i + 2);
                i += 2;
                continue;
            }
            if (c === '[' || c === '(') {
                const end = readGroup(selector, i, c, c === '[' ? ']' : ')');
                css += selector.slice(i, end + 1);
                i = end + 1;
                continue;
            }
            if (c === ',') {
                group();
                i++;
                continue;
            }
            if (c === '>' || c === '+' || c === '~') {
                step();
                axis = c;
                i++;
                continue;
            }
            if (/\s/.test(c)) {
                if (css || ops.length) {
                    step();
                    axis = ' ';
                }
                i++;
                continue;
            }
            if (c === ':') {
                const m = /^:([\w-]+)\(/.exec(selector.slice(i));
                if (m) {
                    const begin = i + m[0].length - 1,
                        end = readGroup(selector, begin, '(', ')'),
                        op = m[1].toLowerCase();
                    if (procedural.has(op)) {
                        native();
                        ops.push({ op, arg: selector.slice(begin + 1, end).trim() });
                    } else css += selector.slice(i, end + 1);
                    i = end + 1;
                    continue;
                }
            }
            css += c;
            i++;
        }
        group();
        cache.set(selector, groups);
        return groups;
    }
    function unquote(value) {
        return value.replace(/^(['"])([\s\S]*)\1$/, '$2');
    }
    function matchesValue(pattern, value, complete = false) {
        pattern = unquote(pattern.trim());
        if (pattern.startsWith('/') && pattern.lastIndexOf('/') > 0) return api.match(pattern)(value);
        if (complete && pattern.includes('*')) {
            const escaped = pattern
                .split('*')
                .map((s) => api.regexp(s).source)
                .join('.*');
            return new RegExp('^(?:' + escaped + ')$', 'i').test(value);
        }
        return complete ? String(value) === pattern : String(value).includes(pattern);
    }
    function propMatches(el, arg) {
        const eq = arg.indexOf('='),
            pieces = (eq < 0 ? arg : arg.slice(0, eq)).trim().split('.');
        let values = [el];
        for (const piece of pieces) {
            const next = [];
            for (const obj of values) {
                if (obj == null) continue;
                const keys =
                    piece.startsWith('/') || piece.includes('*')
                        ? Object.keys(obj).filter((k) => matchesValue(piece, k, true))
                        : [piece];
                for (const k of keys)
                    if (k !== '__proto__' && k !== 'constructor' && k in Object(obj)) next.push(obj[k]);
            }
            values = next;
        }
        return eq < 0 ? values.length > 0 : values.some((v) => matchesValue(arg.slice(eq + 1), v, true));
    }
    function subject(el, selector) {
        return segments(selector).some((steps) => {
            if (steps.length === 1 && steps[0].axis === ' ') return operations([el], steps[0].ops).includes(el);
            return evaluate(steps, el.getRootNode()).includes(el);
        });
    }
    function operations(set, ops) {
        for (const { op, arg } of ops) {
            switch (op) {
                case 'css':
                    set = set.filter((n) => n.matches(arg));
                    break;
                case 'contains':
                case 'has-text':
                case '-abp-contains':
                    set = set.filter((n) => matchesValue(arg, n.textContent));
                    break;
                case 'is':
                case 'where':
                    set = set.filter((n) => subject(n, arg));
                    break;
                case 'not':
                    set = set.filter((n) => !subject(n, arg));
                    break;
                case 'has':
                case 'if':
                case '-abp-has':
                    set = set.filter((n) => query(arg, n).length > 0);
                    break;
                case 'if-not':
                    set = set.filter((n) => query(arg, n).length === 0);
                    break;
                case 'upward':
                case 'nth-ancestor':
                    set = set
                        .map((n) => {
                            if (!/^\d+$/.test(arg)) return n.parentElement?.closest(arg);
                            let level = Number(arg);
                            while (n && level-- > 0) n = n.parentElement;
                            return n;
                        })
                        .filter(Boolean);
                    break;
                case 'matches-css':
                case 'matches-css-before':
                case 'matches-css-after': {
                    let spec = arg,
                        pseudo = op === 'matches-css' ? null : '::' + op.split('-').at(-1);
                    const m = /^(before|after)\s*,\s*/.exec(spec);
                    if (m) {
                        pseudo = '::' + m[1];
                        spec = spec.slice(m[0].length);
                    }
                    const colon = spec.indexOf(':');
                    if (colon < 1) return [];
                    const property = spec.slice(0, colon).trim();
                    set = set.filter((n) => {
                        const v = computed(n, pseudo).getPropertyValue(property);
                        return matchesValue(
                            spec.slice(colon + 1),
                            property === 'content' ? unquote(v) : v,
                            true
                        );
                    });
                    break;
                }
                case 'matches-attr': {
                    const eq = arg.indexOf('='),
                        name = eq < 0 ? arg : arg.slice(0, eq);
                    set = set.filter((n) =>
                        [...n.attributes].some(
                            (a) =>
                                matchesValue(name, a.name, true) &&
                                (eq < 0 || matchesValue(arg.slice(eq + 1), a.value, true))
                        )
                    );
                    break;
                }
                case 'matches-property':
                    set = set.filter((n) => propMatches(n, arg));
                    break;
                case 'matches-path':
                    if (!api.match(arg)(location.pathname + location.search)) return [];
                    break;
                case 'min-text-length':
                    set = set.filter((n) => n.textContent.length >= Number(arg));
                    break;
                case 'xpath': {
                    const found = [];
                    for (const n of set) {
                        const nodes = document.evaluate(
                            arg,
                            n,
                            null,
                            XPathResult.ORDERED_NODE_SNAPSHOT_TYPE,
                            null
                        );
                        for (let i = 0; i < nodes.snapshotLength; i++) {
                            const e = nodes.snapshotItem(i);
                            if (e instanceof Element) found.push(e);
                        }
                    }
                    set = found;
                    break;
                }
                case 'others': {
                    const keep = new Set(set),
                        other = new Set();
                    for (let el of set)
                        while (el && el !== document.body) {
                            keep.add(el);
                            for (const n of el.parentElement?.children || []) other.add(n);
                            el = el.parentElement;
                        }
                    set = [...other].filter((n) => !keep.has(n));
                    break;
                }
            }
            if (!set.length) break;
        }
        return set;
    }
    function evaluate(steps, root) {
        let current = [root];
        for (const [position, step] of steps.entries()) {
            const first = step.ops[0],
                native = first.op === 'css' ? first.arg : '*';
            const ops = first.op === 'css' ? step.ops.slice(1) : step.ops;
            if (position === 0 && first.op === 'xpath' && step.axis === ' ') {
                current = operations(current, ops);
                continue;
            }
            const next = new Set();
            for (const el of current) {
                if (step.axis === ' ') {
                    if (native === ':scope' && el instanceof Element) next.add(el);
                    else for (const n of el.querySelectorAll(native)) next.add(n);
                } else if (step.axis === '>') {
                    for (const n of el.children || []) if (n.matches(native)) next.add(n);
                } else {
                    for (let n = el.nextElementSibling; n; n = n.nextElementSibling) {
                        if (n.matches(native)) next.add(n);
                        if (step.axis === '+') break;
                    }
                }
            }
            current = operations([...next], ops);
        }
        return current;
    }
    function query(selector, root = document) {
        if (
            !/^\s*[>+~]|:(?:contains|has-text|-abp-|if|matches-|min-text-length|upward|nth-ancestor|xpath|others|watch-attr)/i.test(
                selector
            )
        ) {
            try {
                return Array.from(root.querySelectorAll(selector));
            } catch (_) {
                /* Older WebView without native :has(). */
            }
        }
        return [...new Set(segments(selector).flatMap((s) => evaluate(s, root)))];
    }
    const rules = [];
    for (let [selector, style] of api.plan.extended) {
        try {
            let remove = /^\s*remove\s*:\s*true\s*;?\s*$/i.test(style),
                action = null;
            const m = /:(remove|style|remove-attr|remove-class)\(([\s\S]*)\)\s*$/.exec(selector);
            if (m) {
                selector = selector.slice(0, m.index) || '*';
                if (m[1] === 'remove') remove = true;
                else if (m[1] === 'style') style = m[2];
                else action = { type: m[1], value: m[2] };
            }
            const props = document.createElement('span').style;
            props.cssText = style;
            const declarations = Array.from(props).map((k) => [
                k,
                props.getPropertyValue(k),
                props.getPropertyPriority(k) || 'important',
            ]);
            segments(selector);
            rules.push({ selector, declarations, remove, action });
        } catch (_) {}
    }
    const applied = new Map();
    api.observe(() => {
        const desired = new Map();
        for (const rule of rules) {
            let nodes;
            try {
                nodes = query(rule.selector);
            } catch (_) {
                continue;
            }
            for (const n of nodes) {
                if (rule.remove) {
                    if (n !== document.documentElement && n !== document.body) n.remove();
                    continue;
                }
                if (rule.action) {
                    const { type, value } = rule.action;
                    if (type === 'remove-attr')
                        for (const a of [...n.attributes])
                            if (matchesValue(value, a.name, true)) n.removeAttribute(a.name);
                    if (type === 'remove-class')
                        for (const c of [...n.classList])
                            if (matchesValue(value, c, true)) n.classList.remove(c);
                    continue;
                }
                if (!n.style) continue;
                if (!desired.has(n)) desired.set(n, new Map());
                for (const [k, v, p] of rule.declarations) desired.get(n).set(k, [v, p]);
            }
        }
        for (const [n, old] of applied) {
            for (const [k, prev] of old) {
                if (desired.get(n)?.has(k)) continue;
                if (n.style.getPropertyValue(k) === prev.last)
                    n.style.setProperty(k, prev.value, prev.priority);
                old.delete(k);
            }
            if (!old.size) applied.delete(n);
        }
        for (const [n, props] of desired) {
            if (!applied.has(n)) applied.set(n, new Map());
            const old = applied.get(n);
            for (const [k, [v, p]] of props) {
                if (!old.has(k))
                    old.set(k, {
                        value: n.style.getPropertyValue(k),
                        priority: n.style.getPropertyPriority(k),
                        last: v,
                    });
                if (n.style.getPropertyValue(k) !== v || n.style.getPropertyPriority(k) !== p)
                    n.style.setProperty(k, v, p);
                old.get(k).last = n.style.getPropertyValue(k);
            }
        }
    });
});

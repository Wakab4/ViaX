(function (key, modules, protectFingerprint, injectNativeCss) {
    'use strict';
    const main = window === window.top;
    const page = location.href;
    const embedded = !main && (page === 'about:blank' || page === 'about:srcdoc');
    if ((!embedded && !/^https?:$/.test(location.protocol)) || typeof window.via?.pageFilters !== 'function') return;
    const installed = Symbol.for('ViaX.contentFilters');
    if (window[installed]) return;
    const packed = window.via.pageFilters(key, page, main);
    if (!packed) return;
    const plan = JSON.parse(packed);
    const PageFunction = window.Function;
    Object.defineProperty(window, installed, { value: true });
    if (plan.fingerprint) {
        protectFingerprint(plan.fingerprint);
        if (Object.keys(plan).length === 1) return;
    }
    const handlers = new Map();
    const aborts = new Set();
    let listensForAborts = false;
    const apply = Reflect.apply;
    const descriptor = Object.getOwnPropertyDescriptor;
    const define = Object.defineProperty;
    const stringify = Function.prototype.call.bind(Function.prototype.toString);
    const nativeTimeout = window.setTimeout.bind(window);
    const nativeClear = window.clearTimeout.bind(window);
    const nativeListen = EventTarget.prototype.addEventListener;
    const currentScript = descriptor(Document.prototype, 'currentScript')?.get;
    const textContent = descriptor(Node.prototype, 'textContent')?.get;
    const observerJobs = new Set();
    let observer,
        queued = false;
    function drain() {
        queued = false;
        for (const fn of [...observerJobs]) {
            try {
                fn();
            } catch (_) {
                /* A page can remove a target during delivery. */
            }
        }
    }
    function observe(fn) {
        observerJobs.add(fn);
        if (!observer) {
            observer = new MutationObserver(() => {
                if (!queued) {
                    queued = true;
                    nativeTimeout(drain, 30);
                }
            });
            observer.observe(document, {
                subtree: true,
                childList: true,
                attributes: true,
                characterData: true,
            });
        }
        fn();
        return () => {
            observerJobs.delete(fn);
            if (!observerJobs.size) {
                observer.disconnect();
                observer = null;
            }
        };
    }
    function regexp(s, global = false) {
        s = String(s ?? '');
        const end = s.lastIndexOf('/');
        if (s[0] === '/' && end > 0 && /^[dgimsuvy]*$/.test(s.slice(end + 1))) {
            const flags = s.slice(end + 1);
            return new RegExp(s.slice(1, end), global && !flags.includes('g') ? flags + 'g' : flags);
        }
        return new RegExp(s.replace(/[.*+?^$\x7b\x7d()|[\]\\]/g, '\\$&'), global ? 'g' : '');
    }
    function match(s = '') {
        const negate = s.startsWith('!');
        const re = regexp(negate ? s.slice(1) : s);
        return (value) => {
            re.lastIndex = 0;
            return re.test(String(value)) !== negate;
        };
    }
    function source(fn) {
        try {
            return typeof fn === 'function' ? stringify(fn) : String(fn);
        } catch (_) {
            return '';
        }
    }
    function stack(pattern) {
        if (!pattern) return true;
        const trace = new Error().stack || '';
        const script = currentScript?.call(document);
        if (pattern === 'inlineScript') return !!script && !script.src;
        if (pattern === 'injectedScript') return !script && /eval|<anonymous>/.test(trace);
        return match(pattern)(trace);
    }
    function abort() {
        const id = 'via-filter-' + Math.random().toString(36).slice(2);
        if (!listensForAborts) {
            listensForAborts = true;
            apply(nativeListen, window, [
                'error',
                (event) => {
                    if (event.error && aborts.delete(event.error.message)) event.preventDefault();
                },
                true,
            ]);
        }
        aborts.add(id);
        if (aborts.size > 200) aborts.delete(aborts.values().next().value);
        throw new ReferenceError(id);
    }
    function inlineSource() {
        const node = currentScript?.call(document);
        if (!node) return null;
        if (!node.src) return textContent?.call(node) ?? node.textContent;
        const prefix = 'data:text/javascript;base64,';
        if (node.src.startsWith(prefix)) {
            try {
                return atob(node.src.slice(prefix.length));
            } catch (_) {}
        }
        return null;
    }
    const skipWrite = Symbol();
    function slot(owner, name, onRead, onWrite, beforeRead) {
        const own = descriptor(owner, name);
        if (own && !own.configurable) return;
        let entry = own,
            base = owner;
        while (!entry && (base = Object.getPrototypeOf(base))) entry = descriptor(base, name);
        let stored = entry?.value,
            assigned = !!own;
        const result = {
            configurable: true,
            enumerable: own?.enumerable ?? false,
            get() {
                if (beforeRead) beforeRead();
                const parent = Object.getPrototypeOf(owner);
                const value =
                    !assigned && parent
                        ? Reflect.get(parent, name, this)
                        : entry?.get
                          ? apply(entry.get, this, [])
                          : stored;
                return onRead(value);
            },
        };
        if (!entry || entry.writable || entry.set) {
            result.set = function (next) {
                next = onWrite(next);
                if (next === skipWrite) return;
                if (entry?.set) apply(entry.set, this, [next]);
                else if (this === owner) {
                    stored = next;
                    if (!assigned) {
                        assigned = true;
                        define(owner, name, { enumerable: true });
                    }
                } else
                    define(this, name, { configurable: true, enumerable: true, writable: true, value: next });
            };
        }
        define(owner, name, result);
    }
    const identity = (value) => value;
    function property(path, get, set = identity, beforeRead, watchReplacement = false) {
        const parts = path.split('.');
        if (parts[0] === 'window' || parts[0] === 'globalThis') parts.shift();
        if (!parts.length || parts.some((p) => !/^[\w$]+$/.test(p) || p === '__proto__')) return;
        function bind(owner, i) {
            if (!owner || (typeof owner !== 'object' && typeof owner !== 'function')) return;
            const name = parts[i];
            if (i === parts.length - 1) {
                slot(owner, name, get, set, beforeRead);
                return;
            }
            const next = owner[name];
            if (next != null) bind(next, i + 1);
            if (next == null || watchReplacement)
                slot(owner, name, identity, (v) => {
                    bind(v, i + 1);
                    return v;
                });
        }
        bind(window, 0);
    }
    function method(path, intercept, construct = false) {
        const cache = new WeakMap();
        property(path, (fn) => {
            if (typeof fn !== 'function') return fn;
            if (!cache.has(fn)) {
                let running = false;
                function call(target, self, args, original) {
                    if (running) return original();
                    running = true;
                    try {
                        return intercept(target, self, args, original);
                    } finally {
                        running = false;
                    }
                }
                const traps = {
                    apply(target, self, args) {
                        return call(target, self, args, () => apply(target, self, args));
                    },
                };
                if (construct)
                    traps.construct = (target, args, ctor) =>
                        call(target, null, args, () => Reflect.construct(target, args, ctor));
                cache.set(fn, new Proxy(fn, traps));
            }
            return cache.get(fn);
        });
    }
    function constant(input, trusted = false) {
        const named = {
            undefined: () => undefined,
            null: () => null,
            true: () => true,
            false: () => false,
            NaN: () => NaN,
            emptyArr: () => [],
            emptyArray: () => [],
            emptyObj: () => ({}),
            yes: () => 'yes',
            no: () => 'no',
            '[]': () => [],
            '{}': () => ({}),
            '': () => '',
            emptyStr: () => '',
            noopFunc: () => () => {},
            trueFunc: () => () => true,
            falseFunc: () => () => false,
            throwFunc: () => () => {
                throw new Error();
            },
            noopCallbackFunc: () => () => () => {},
            noopPromiseResolve: () => () => Promise.resolve(new Response('')),
            noopPromiseReject: () => () => Promise.reject(),
            noopPromiseResolveFunc: () => () => Promise.resolve(),
            noopPromiseRejectFunc: () => () => Promise.reject(),
        };
        if (Object.hasOwn(named, input)) return named[input]();
        if (/^-?\d+$/.test(input) && (trusted || Math.abs(Number(input)) <= 32767)) return Number(input);
        if (trusted) {
            try {
                return JSON.parse(input);
            } catch (_) {
                return input;
            }
        }
        throw new TypeError('Unsupported constant');
    }
    const add = (name, fn) => handlers.set(name, fn);
    const ctx = {
        add,
        apply,
        descriptor,
        define,
        match,
        regexp,
        source,
        stack,
        abort,
        inlineSource,
        property,
        method,
        constant,
        observe,
        skipWrite,
        timeout: nativeTimeout,
        clear: nativeClear,
        listen: nativeListen,
        plan,
        clean: (url, type, verb) => window.via.filterAddress(key, location.href, String(url), type, verb, main),
    };
    for (const register of modules) register(ctx);
    if (plan.popup) {
        function denied(url) {
            if (url == null || url === '') return false;
            try {
                const target = new URL(url, document.baseURI);
                return /^https?:$/.test(target.protocol) && ctx.clean(target.href, 'popup', 'GET') === '';
            } catch (_) {
                return false;
            }
        }
        method('open', (_fn, _self, args, forward) => {
            const target = String(args[1] || '_blank').toLowerCase();
            if (!['_self', '_parent', '_top'].includes(target) && denied(args[0])) return null;
            return forward();
        });
        const checkLink = (event) => {
            const link = event
                .composedPath()
                .find((n) => n instanceof HTMLAnchorElement || n instanceof HTMLAreaElement);
            if (
                link &&
                (link.target.toLowerCase() === '_blank' ||
                    event.ctrlKey ||
                    event.metaKey ||
                    event.button === 1) &&
                denied(link.href)
            )
                event.preventDefault();
        };
        apply(nativeListen, window, ['click', checkLink, true]);
        apply(nativeListen, window, ['auxclick', checkLink, true]);
    }
    if (plan.clean) {
        const links = {
            HTMLScriptElement: ['src', 'script'],
            HTMLImageElement: ['src', 'image'],
            HTMLIFrameElement: ['src', 'subdocument'],
            HTMLLinkElement: ['href', 'stylesheet'],
            HTMLAnchorElement: ['href', 'document'],
            HTMLMediaElement: ['src', 'media'],
            HTMLSourceElement: ['src', 'media'],
        };
        function cleaned(value, type) {
            if (typeof value !== 'string' || !value.includes('?')) return value;
            try {
                const target = new URL(value, document.baseURI);
                if (!/^https?:$/.test(target.protocol)) return value;
                const next = ctx.clean(target.href, type, 'GET');
                return next && next !== target.href ? next : value;
            } catch (_) {
                return value;
            }
        }
        for (const [name, [attribute, type]] of Object.entries(links)) {
            const proto = window[name]?.prototype,
                d = proto && descriptor(proto, attribute);
            if (d?.set && d.configurable)
                define(proto, attribute, {
                    ...d,
                    set(value) {
                        d.set.call(this, cleaned(value, type));
                    },
                });
        }
        method('Element.prototype.setAttribute', (fn, el, args, fwd) => {
            if (typeof args[1] !== 'string' || !args[1].includes('?')) return fwd();
            const pair = Object.entries(links).find(
                ([name, [attr]]) =>
                    window[name] && el instanceof window[name] && attr === String(args[0]).toLowerCase()
            );
            return pair ? apply(fn, el, [args[0], cleaned(args[1], pair[1][1])]) : fwd();
        });
    }
    for (const call of plan.scripts || []) {
        try {
            handlers.get(call[0])?.(...call.slice(1));
        } catch (_) {
            /* Ignore an invalid subscription argument. */
        }
    }
    for (const source of plan.javascript || []) {
        try {
            // Run trusted rules in page scope without capturing the native bridge key.
            PageFunction(source).call(window);
        } catch (_) {
            // A malformed rule or a site's CSP may prevent this one rule from running.
        }
    }
    if (plan.css && injectNativeCss) {
        let inserted = false;
        function insert() {
            if (inserted || !document.head) return;
            inserted = true;
            const style = document.createElement('style');
            style.textContent = plan.css;
            document.head.appendChild(style);
        }
        insert();
        if (!inserted) {
            const ready = new MutationObserver(() => {
                if (document.head) {
                    ready.disconnect();
                    insert();
                }
            });
            ready.observe(document, { childList: true, subtree: true });
        }
    }
});

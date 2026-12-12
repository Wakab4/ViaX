(function registerPropertyFilters(api) {
    'use strict';
    const { add, property, method, match, stack, source, constant, abort, apply } = api;
    add('abort-current-inline-script', (path, search) => {
        const pattern = api.regexp(search);
        const inspect = (value) => {
            const text = api.inlineSource();
            pattern.lastIndex = 0;
            if (text && pattern.test(text)) abort();
            return value;
        };
        property(path, (v) => v, inspect, inspect);
    });
    add('abort-on-property-read', (path) =>
        property(
            path,
            (v) => v,
            (v) => v,
            abort
        )
    );
    add('abort-on-property-write', (path) => property(path, (v) => v, abort));
    add('abort-on-stack-trace', (path, caller) => {
        if (!caller) return;
        const inspect = (value) => {
            if (stack(caller)) abort();
            return value;
        };
        property(path, (v) => v, inspect, inspect);
    });

    function setConstant(path, input, caller, wrapper, trusted, watchReplacement) {
        let value = constant(input, trusted);
        const base = value;
        if (wrapper === 'asFunction') value = () => base;
        if (wrapper === 'asCallback') value = () => () => base;
        if (wrapper === 'asResolved') value = Promise.resolve(base);
        if (wrapper === 'asRejected') {
            value = Promise.reject(base);
            value.catch(() => {});
        }
        let released = false;
        const incompatible = (v) => !trusted && v != null && value != null && typeof v !== typeof value;
        property(
            path,
            (original) => {
                if (incompatible(original)) released = true;
                return released || !stack(caller) ? original : value;
            },
            (next) => {
                if (incompatible(next)) released = true;
                return released || !stack(caller) ? next : api.skipWrite;
            },
            undefined,
            watchReplacement
        );
    }
    add('set-constant', (path, input, caller, wrapper, track) =>
        setConstant(path, input, caller, wrapper, false, track === 'true')
    );
    add('trusted-set-constant', (path, input, caller) => setConstant(path, input, caller, '', true));

    add('prevent-window-open', (filter = '', delay, replacement) => {
        if (/^\d+$/.test(filter)) {
            const re = api.regexp(delay || '');
            const positive = Number(filter) !== 0;
            method('open', (_fn, _self, args, forward) => {
                re.lastIndex = 0;
                if (re.test(String(args[0] || '')) !== positive) return forward();
                const pair = /^\{([\w$]+)=(\w+)\}$/.exec(replacement || '');
                if (pair) return { [pair[1]]: constant(pair[2]) };
                return constant(replacement || 'noopFunc');
            });
            return;
        }
        const matches = match(filter);
        method('open', (_fn, _self, args, forward) => {
            if (!matches(args.join(' '))) return forward();
            const seconds = Number.parseInt(delay, 10);
            if (!(seconds >= 0)) return null;
            const tag = document.createElement(replacement === 'obj' ? 'object' : 'iframe');
            tag.setAttribute('aria-hidden', 'true');
            tag.style.cssText =
                'position:fixed!important;width:1px!important;height:1px!important;left:-9999px!important;pointer-events:none!important';
            const root = document.body || document.documentElement;
            root?.appendChild(tag);
            const w = tag.contentWindow || {
                closed: false,
                close() {
                    this.closed = true;
                },
                focus() {},
                blur() {},
                postMessage() {},
            };
            api.timeout(() => tag.remove(), Math.max(0, seconds * 1000));
            return w;
        });
    });

    add('prevent-addEventListener', (type = '', callback = '', option = '', selectors = '') => {
        if ((!type && !callback) || (option && option !== 'elements')) return;
        const eventMatches = match(type),
            handlerMatches = match(callback);
        method('EventTarget.prototype.addEventListener', (_fn, target, args, forward) => {
            const fn = typeof args[1] === 'function' ? args[1] : args[1]?.handleEvent;
            const selector = option === 'elements' ? selectors : '';
            const selected =
                !selector ||
                (selector === 'window'
                    ? target === window
                    : selector === 'document'
                      ? target === document
                      : target instanceof Element && target.matches(selector));
            if (!selected || !eventMatches(args[0]) || !handlerMatches(source(fn))) return forward();
        });
    });
    for (const timer of ['setTimeout', 'setInterval']) {
        add('prevent-' + timer, (callback = '', delay) => {
            if (!callback && delay === undefined) return;
            const matches = match(callback);
            const acceptsDelay =
                delay == null || delay === '*'
                    ? () => true
                    : (value) =>
                          delay.startsWith('!')
                              ? Number(value) !== Number(delay.slice(1))
                              : Number(value) === Number(delay);
            method(timer, (fn, self, args, forward) => {
                if (!matches(source(args[0])) || !acceptsDelay(String(Number(args[1]) || 0))) return forward();
                return apply(fn, self, [() => {}, args[1]]);
            });
        });
        add('adjust-' + timer, (callback = '', delay = '1000', factor = '0.05') => {
            const matches = match(callback),
                scale = Math.max(0.02, Math.min(50, Number(factor) || 0.05));
            method(timer, (fn, self, args, forward) => {
                if (!matches(source(args[0])) || (delay !== '*' && Number(args[1]) !== Number(delay)))
                    return forward();
                const copy = args.slice();
                copy[1] = (Number(copy[1]) || 0) * scale;
                return apply(fn, self, copy);
            });
        });
    }
    add('prevent-requestAnimationFrame', (pattern = '') => {
        const matches = match(pattern);
        method('requestAnimationFrame', (fn, self, args, forward) =>
            matches(source(args[0])) ? apply(fn, self, [() => {}]) : forward()
        );
    });
    add('prevent-eval-if', (pattern = '') => {
        const matches = match(pattern);
        method('eval', (_fn, _self, args, forward) => (matches(args[0]) ? undefined : forward()));
    });
    add('noeval', () => method('eval', () => undefined));
    add('prevent-constructor', (path, pattern = '') => {
        const matches = match(pattern);
        method(
            path,
            (_fn, _self, args, forward) => {
                if (matches(args.join(' '))) abort();
                return forward();
            },
            true
        );
    });
    function resultText(value, search, replacement, base64) {
        if (typeof value !== 'string') return value;
        try {
            const original = base64 ? atob(value) : value;
            const output = original.replace(api.regexp(search === '*' ? '/[\\s\\S]*/' : search), replacement);
            return base64 ? btoa(output) : output;
        } catch (_) {
            return value;
        }
    }
    add('trusted-replace-outbound-text', (path, search, replacement = '', encoding = '', caller) => {
        method(path, (_fn, _self, _args, forward) => {
            const output = forward();
            return stack(caller) ? resultText(output, search, replacement, encoding === 'base64') : output;
        });
    });
    function signature(raw) {
        if (raw === '' || raw === ' ') return () => true;
        if (raw.startsWith('/')) return (v) => match(raw)(typeof v === 'function' ? source(v) : v);
        let parsed;
        try {
            parsed = JSON.parse(raw);
        } catch (_) {
            return (v) => v === raw;
        }
        function contains(v, expected) {
            if (!expected || typeof expected !== 'object') return v === expected;
            return (
                !!v && typeof v === 'object' && Object.keys(expected).every((k) => contains(v[k], expected[k]))
            );
        }
        return (v) => contains(v, parsed);
    }
    add('trusted-suppress-native-method', (path, argsPattern, how = 'abort', caller) => {
        const parts = argsPattern.split('|').map(signature);
        method(path, (_fn, _self, args, forward) => {
            if (!stack(caller) || !parts.every((test, i) => test(args[i]))) return forward();
            if (how === 'abort') abort();
        });
    });
    add('trusted-replace-argument', (path, index, input, filter, caller) => {
        const matches = match(filter);
        let change;
        if (input?.startsWith('replace:/')) {
            const fields = [];
            let part = '';
            for (let i = 9; i < input.length; i++) {
                const c = input[i];
                if (c === '\\' && i + 1 < input.length) {
                    const next = input[++i];
                    part += next === '/' ? '/' : '\\' + next;
                } else if (c === '/' && fields.length < 2) {
                    fields.push(part);
                    part = '';
                } else part += c;
            }
            if (fields.length !== 2) return;
            const re = new RegExp(fields[0], part);
            change = (old) => {
                const text = String(old),
                    result = text.replace(re, fields[1]);
                return result === text ? old : result;
            };
        } else if (input?.startsWith('json:')) {
            const value = JSON.parse(input.slice(5));
            change = () => value;
        } else change = () => constant(input, true);
        method(path, (fn, self, args, forward) => {
            const i = Number(index) < 0 ? args.length + Number(index) : Number(index);
            const canReplace = index === 'this' || (Number.isInteger(i) && i >= 0 && i < args.length);
            if (!canReplace || !stack(caller)) return forward();
            const old = index === 'this' ? self : args[i];
            if (!matches(typeof old === 'function' ? source(old) : old)) return forward();
            const replacement = change(old);
            if (index === 'this') return apply(fn, replacement, args);
            const copy = args.slice();
            copy[i] = replacement;
            return apply(fn, self, copy);
        });
    });

    const storageValues = new Set([
        '',
        'true',
        'false',
        't',
        'f',
        'y',
        'n',
        'yes',
        'no',
        'on',
        'off',
        'ok',
        '1',
        '0',
        'null',
        'undefined',
        'emptyArr',
        'emptyObj',
        '[]',
        '{}',
        'allowed',
        'denied',
        'accepted',
        'rejected',
        'allow',
        'deny',
        'accept',
        'reject',
        'enabled',
        'disabled',
        'necessary',
        'required',
        '$remove$',
    ]);
    function storageValue(value, trusted) {
        if (trusted) {
            if (value === '$now$') return String(Date.now());
            if (value === '$currentDate$') return new Date().toString();
            if (value === '$currentISODate$') return new Date().toISOString();
            return value;
        }
        if (
            !storageValues.has(value.toLowerCase()) &&
            !storageValues.has(value) &&
            !(/^-?\d+$/.test(value) && Math.abs(Number(value)) <= 32767)
        )
            return null;
        return value === 'emptyArr' ? '[]' : value === 'emptyObj' ? '{}' : value;
    }
    for (const [name, prop] of [
        ['local', 'localStorage'],
        ['session', 'sessionStorage'],
    ]) {
        for (const trusted of [false, true])
            add((trusted ? 'trusted-' : '') + 'set-' + name + '-storage-item', (key, input) => {
                const storage = window[prop],
                    value = storageValue(input, trusted);
                if (value == null) return;
                if (value === '$remove$') {
                    const matches = key.startsWith('/') ? match(key) : (k) => k === key;
                    for (const k of Object.keys(storage)) if (matches(k)) storage.removeItem(k);
                } else if (storage.getItem(key) !== value) storage.setItem(key, value);
            });
    }
    function cookie(name, input, expires, path, domain, reload, trusted) {
        const value = storageValue(input, trusted);
        if (
            value == null ||
            !name ||
            /[\s=;\r\n]/.test(name) ||
            /[;\r\n]/.test(value) ||
            (path && /[;\r\n]/.test(path)) ||
            (domain && /[;\r\n]/.test(domain))
        )
            return;
        const item = name + '=' + value;
        if (document.cookie.split(/;\s*/).includes(item)) return;
        let entry = item + (path === 'none' ? '' : '; path=' + (path || '/'));
        if (domain) entry += '; domain=' + domain;
        if (expires) {
            const seconds = expires === '1year' ? 31536000 : expires === '1day' ? 86400 : Number(expires);
            if (!Number.isFinite(seconds)) return;
            entry += '; max-age=' + Math.trunc(seconds);
        }
        if (/^__(?:Host|Secure)-/.test(name)) entry += '; secure';
        document.cookie = entry;
        if (reload && document.cookie.split(/;\s*/).includes(item)) location.reload();
    }
    for (const reload of [false, true]) {
        const suffix = reload ? '-reload' : '';
        add('set-cookie' + suffix, (n, v, path, domain) => cookie(n, v, '', path, domain, reload, false));
        add('trusted-set-cookie' + suffix, (n, v, expires, path, domain) =>
            cookie(n, v, expires, path, domain, reload, true)
        );
    }
    add('remove-cookie', (pattern = '') => {
        const matches = match(pattern);
        const remove = () => {
            const labels = location.hostname.split('.');
            for (const item of document.cookie.split(/;\s*/)) {
                const name = item.split('=')[0];
                if (!name || !matches(name)) continue;
                for (const path of new Set(['/', location.pathname, location.pathname.replace(/[^/]*$/, '')])) {
                    const expired = name + '=;max-age=0;path=' + path;
                    document.cookie = expired;
                    for (let i = 0; i < labels.length - 1; i++)
                        document.cookie = expired + ';domain=' + labels.slice(i).join('.');
                }
            }
        };
        remove();
        apply(api.listen, window, ['pagehide', remove]);
    });
    add('remove-request-query-parameter', (pattern) => {
        const matches = match(pattern),
            u = new URL(location.href);
        let changed = false;
        for (const k of [...u.searchParams.keys()])
            if (matches(k)) {
                u.searchParams.delete(k);
                changed = true;
            }
        if (changed) history.replaceState(history.state, '', u.href);
    });
    add('close-window', (pattern = '') => {
        if (match(pattern)(location.pathname + location.search)) window.close();
    });
    add('prevent-navigation', (pattern = '') => {
        const matches = match(pattern);
        if (window.navigation)
            apply(api.listen, window.navigation, [
                'navigate',
                (e) => {
                    if (e.cancelable && matches(e.destination.url)) e.preventDefault();
                },
            ]);
        apply(api.listen, window, [
            'click',
            (e) => {
                const link = e.composedPath().find((n) => n instanceof HTMLAnchorElement);
                if (link && matches(link.href)) e.preventDefault();
            },
            true,
        ]);
    });
    add('prevent-refresh', (delay) => {
        const stop = () => window.stop();
        const seen = new WeakSet();
        api.observe(() => {
            for (const tag of document.querySelectorAll('meta[http-equiv="refresh" i]')) {
                if (seen.has(tag)) continue;
                seen.add(tag);
                const seconds = Number.parseFloat(delay ?? tag.content) || 0;
                tag.remove();
                api.timeout(stop, Math.max(0, seconds) * 1000);
            }
        });
    });
});

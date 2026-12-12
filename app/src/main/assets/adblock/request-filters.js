(function registerRequestFilters(api) {
    'use strict';
    const rules = { fetch: [], xhr: [] };
    const originalParse = JSON.parse,
        originalStringify = JSON.stringify;
    function fields(input) {
        return (input || '').match(/(?:\\.|\/(?:\\.|[^/])*\/[a-z]*|[^\s])+/g) || [];
    }
    function requestMatches(pattern) {
        const tests = fields(pattern)
            .filter((part) => part !== '*')
            .map((part) => {
                const pair =
                    /^(url|method|headers|body|mode|credentials|cache|redirect|referrer|referrerPolicy|integrity|keepalive|signal|async|user|password):([\s\S]*)$/.exec(
                        part
                    );
                return { key: pair ? pair[1] : 'url', matches: api.match(pair ? pair[2] : part) };
            });
        return (data) => tests.every((t) => t.matches(data[t.key] ?? ''));
    }
    function bodyValue(text = '') {
        if (text === 'true') return Math.random().toString(36).slice(2, 12);
        if (!text || text === 'emptyStr') return '';
        if (text === 'emptyObj') return '{}';
        if (text === 'emptyArr') return '[]';
        const length = /^length:(\d+)(?:-(\d+))?$/.exec(text);
        if (length) {
            const min = Number(length[1]),
                max = Number(length[2] || min);
            if (max < min || max > 500000) return '';
            const size = min + Math.floor(Math.random() * (max - min + 1));
            return Math.random()
                .toString(36)
                .slice(2)
                .padEnd(10, 'x')
                .repeat(Math.ceil(size / 10))
                .slice(0, size);
        }
        return '';
    }
    function define(obj, properties) {
        for (const [name, value] of Object.entries(properties))
            Object.defineProperty(obj, name, { configurable: true, value });
        return obj;
    }
    function fakeFetch(rule, req) {
        let config = {};
        if (rule.config) {
            if (rule.config.startsWith('{')) {
                try {
                    config = originalParse(rule.config) || {};
                } catch (_) {}
            } else config = { type: rule.config };
        }
        const type =
            config.type ||
            (req.mode === 'no-cors'
                ? 'opaque'
                : new URL(req.url).origin === location.origin
                  ? 'basic'
                  : 'cors');
        const opaque = ['opaque', 'opaqueredirect', 'error'].includes(type);
        const status = Number.isInteger(config.status) ? config.status : opaque ? 0 : 200;
        const data = opaque || [204, 205, 304].includes(status) ? null : bodyValue(rule.body || 'emptyObj');
        function make() {
            const response = new Response(data, {
                status: status >= 200 && status <= 599 ? status : 200,
                statusText: opaque ? '' : (config.statusText ?? 'OK'),
            });
            return define(response, {
                url: opaque ? '' : req.url,
                status,
                type,
                redirected: config.redirected === true,
                ok: typeof config.ok === 'boolean' ? config.ok : status >= 200 && status < 300,
                clone: () => {
                    if (response.bodyUsed) throw new TypeError('Body already used');
                    return make();
                },
            });
        }
        return make();
    }
    function responseWith(original, text) {
        const headers = new Headers(original.headers);
        headers.delete('Content-Length');
        headers.delete('Content-Encoding');
        const result = new Response(text, {
            status: original.status,
            statusText: original.statusText,
            headers,
        });
        return define(result, { url: original.url, type: original.type, redirected: original.redirected });
    }
    const replace = (pattern, replacement) => {
        const re = api.regexp(pattern === '*' ? '/[\\s\\S]*/' : pattern);
        return (text) => text.replace(re, replacement);
    };
    function transformJson(paths, required) {
        return (text) => {
            try {
                const obj = originalParse(text),
                    before = originalStringify(obj);
                const output = originalStringify(api.json.prune(obj, paths, required));
                return output === before ? text : output;
            } catch (_) {
                return text;
            }
        };
    }
    function makeXml(selector, required) {
        const nodes = (doc, s) => {
            if (!s) return [];
            if (!s.startsWith('xpath(')) return [...doc.querySelectorAll(s)];
            const result = doc.evaluate(
                s.slice(6, -1),
                doc,
                null,
                XPathResult.ORDERED_NODE_SNAPSHOT_TYPE,
                null
            );
            return Array.from({ length: result.snapshotLength }, (_, i) => result.snapshotItem(i));
        };
        return (text) => {
            if (!text.trimStart().startsWith('<')) return text;
            const doc = new DOMParser().parseFromString(text, 'application/xml');
            if (doc.querySelector('parsererror') || (required && !nodes(doc, required).length)) return text;
            const found = nodes(doc, selector);
            for (const n of found)
                if (n.nodeType === Node.ATTRIBUTE_NODE) n.ownerElement?.removeAttributeNode(n);
                else n.parentNode?.removeChild(n);
            return found.length ? new XMLSerializer().serializeToString(doc) : text;
        };
    }
    function makePlaylist(pattern) {
        const matches = api.match(pattern);
        return (text) => {
            if (!text.trimStart().startsWith('#EXTM3U') || !matches(text)) return text;
            const source = text.split(/\r?\n/),
                lines = [],
                kept = [];
            let cue = null;
            for (const line of source) {
                if (line.startsWith('#EXT-X-CUE-OUT') || /^#UPLYNK-SEGMENT:.*,ad/.test(line)) {
                    if (cue && !matches(cue.join('\n'))) lines.push(...cue);
                    cue = [line];
                } else if (
                    cue &&
                    (line.startsWith('#EXT-X-CUE-IN') || /^#UPLYNK-SEGMENT:.*,(?:segment|content)/.test(line))
                ) {
                    if (!matches(cue.join('\n'))) lines.push(...cue, line);
                    cue = null;
                } else if (cue && !line.startsWith('#EXT-X-ENDLIST')) cue.push(line);
                else lines.push(line);
            }
            if (cue && !matches(cue.join('\n'))) lines.push(...cue);
            let pending = [];
            for (const line of lines) {
                if (line.startsWith('#EXTINF:') || line.startsWith('#EXT-X-STREAM-INF:')) {
                    pending = [line];
                    continue;
                }
                if (pending.length && line.startsWith('#') && !line.startsWith('#EXT-X-ENDLIST')) {
                    pending.push(line);
                    continue;
                }
                if (line && line[0] !== '#') {
                    if (!matches([...pending, line].join('\n'))) kept.push(...pending, line);
                    pending = [];
                    continue;
                }
                kept.push(line);
            }
            return kept.join(text.includes('\r\n') ? '\r\n' : '\n');
        };
    }
    function fetchData(input, init = {}) {
        const req = input instanceof Request ? input : {};
        const meta = { ...init };
        meta.url = new URL(req.url || input, document.baseURI).href;
        for (const key of [
            'method',
            'mode',
            'credentials',
            'cache',
            'redirect',
            'referrer',
            'referrerPolicy',
            'integrity',
            'keepalive',
        ])
            meta[key] = init[key] ?? req[key] ?? (key === 'method' ? 'GET' : '');
        meta.headers = JSON.stringify(Object.fromEntries(new Headers(init.headers ?? req.headers)));
        return meta;
    }
    function observeFetch() {
        api.method('fetch', (fn, self, args, forward) => {
            if (!rules.fetch.length) {
                const raw = args[0] instanceof Request ? args[0].url : String(args[0]);
                if (!api.plan.clean || !raw.includes('?')) return forward();
                const url = new URL(raw, document.baseURI).href;
                const next = api.clean(url, 'xhr', args[1]?.method || args[0]?.method || 'GET');
                if (!next || next === url) return forward();
                return api.apply(fn, self, [
                    args[0] instanceof Request ? new Request(next, args[0]) : next,
                    ...args.slice(1),
                ]);
            }
            let data;
            try {
                data = fetchData(args[0], args[1] || {});
            } catch (_) {
                return forward();
            }
            const matched = rules.fetch.filter((r) => r.matches(data) && api.stack(r.stack));
            const blocked = matched.find((r) => r.prevent);
            if (blocked) return Promise.resolve(fakeFetch(blocked, data));
            let response;
            const clean =
                api.plan.clean && data.url.includes('?') ? api.clean(data.url, 'xhr', data.method) : data.url;
            if (clean && clean !== data.url) {
                let target = clean;
                if (args[0] instanceof Request) {
                    // Only GET/HEAD URLs can be transformed. Retain the Request's fetch options.
                    target = new Request(clean, args[0]);
                }
                response = api.apply(fn, self, [target, ...args.slice(1)]);
            } else response = forward();
            if (!matched.length) return response;
            return response.then(async (res) => {
                if (!res.body || !res.status) return res;
                try {
                    const initial = await res.clone().text();
                    const changed = matched.reduce((v, r) => (r.change ? r.change(v) : v), initial);
                    return changed === initial ? res : responseWith(res, changed);
                } catch (_) {
                    return res;
                }
            });
        });
    }
    function observeXhr() {
        const states = new WeakMap(),
            proto = XMLHttpRequest.prototype;
        const responseGet = Object.getOwnPropertyDescriptor(proto, 'response')?.get;
        const textGet = Object.getOwnPropertyDescriptor(proto, 'responseText')?.get;
        api.method('XMLHttpRequest.prototype.open', (fn, x, args) => {
            const old = states.get(x);
            if (old?.fake) for (const key of old.overrides) delete x[key];
            const method = String(args[0]).toUpperCase(),
                url = new URL(args[1], document.baseURI).href;
            const state = {
                url,
                method,
                async: args[2] !== false,
                user: args[3],
                password: args[4],
                headers: {},
                cache: new Map(),
            };
            states.set(x, state);
            const copy = args.slice();
            return api.apply(fn, x, copy);
        });
        api.method('XMLHttpRequest.prototype.setRequestHeader', (_fn, x, args, forward) => {
            const state = states.get(x);
            if (state) state.headers[String(args[0]).toLowerCase()] = String(args[1]);
            return forward();
        });
        function event(x, type) {
            x.dispatchEvent(type === 'readystatechange' ? new Event(type) : new ProgressEvent(type));
        }
        api.method('XMLHttpRequest.prototype.send', (_fn, x, args, forward) => {
            const s = states.get(x);
            if (!s) return forward();
            const data = { ...s, body: args[0], headers: originalStringify(s.headers) };
            s.matched = rules.xhr.filter((r) => r.matches(data) && api.stack(r.stack));
            const rule = s.matched.find((r) => r.prevent);
            if (!rule) return forward();
            if (s.fake) throw new DOMException('Request already sent', 'InvalidStateError');
            s.fake = true;
            let ready = 1,
                aborted = false;
            const body = bodyValue(rule.body);
            const result = () => {
                switch (x.responseType) {
                    case 'arraybuffer':
                        return new TextEncoder().encode(body).buffer;
                    case 'blob':
                        return new Blob([body]);
                    case 'document':
                        return null;
                    case 'json':
                        try {
                            return originalParse(body);
                        } catch (_) {
                            return null;
                        }
                    default:
                        return body;
                }
            };
            const getters = {
                readyState: () => ready,
                status: () => (ready >= 2 ? 200 : 0),
                statusText: () => (ready >= 2 ? 'OK' : ''),
                responseURL: () => s.url,
                response: () => (ready === 4 ? result() : null),
                responseText: () => {
                    if (x.responseType && x.responseType !== 'text')
                        throw new DOMException('Invalid responseType', 'InvalidStateError');
                    return ready >= 3 ? body : '';
                },
                responseXML: () => null,
            };
            s.overrides = [...Object.keys(getters), 'getResponseHeader', 'getAllResponseHeaders', 'abort'];
            for (const [k, get] of Object.entries(getters))
                Object.defineProperty(x, k, { get, configurable: true });
            define(x, {
                getResponseHeader: () => null,
                getAllResponseHeaders: () => '',
                abort: () => {
                    if (ready === 4) return;
                    aborted = true;
                    ready = 0;
                    event(x, 'abort');
                    event(x, 'loadend');
                },
            });
            const deliver = () => {
                if (aborted || states.get(x) !== s) return;
                for (ready of [2, 3, 4]) {
                    event(x, 'readystatechange');
                    if (aborted || states.get(x) !== s) return;
                }
                event(x, 'load');
                event(x, 'loadend');
            };
            event(x, 'loadstart');
            if (s.async) api.timeout(deliver, 0);
            else deliver();
        });
        for (const [k, get] of [
            ['response', responseGet],
            ['responseText', textGet],
            ['responseXML', Object.getOwnPropertyDescriptor(proto, 'responseXML')?.get],
        ]) {
            const desc = Object.getOwnPropertyDescriptor(proto, k);
            if (!get || !desc.configurable) continue;
            Object.defineProperty(proto, k, {
                ...desc,
                get() {
                    const raw = get.call(this),
                        s = states.get(this);
                    if (this.readyState !== 4 || !s?.matched?.some((r) => r.change)) return raw;
                    if (s.cache.has(k)) return s.cache.get(k);
                    let value = raw;
                    try {
                        if (typeof raw === 'string')
                            value = s.matched.reduce((v, r) => (r.change ? r.change(v) : v), raw);
                        else if (this.responseType === 'json' && raw != null)
                            value = originalParse(
                                s.matched.reduce((v, r) => (r.change ? r.change(v) : v), originalStringify(raw))
                            );
                        else if (raw instanceof Document) {
                            const text = new XMLSerializer().serializeToString(raw);
                            const changed = s.matched.reduce((v, r) => (r.change ? r.change(v) : v), text);
                            if (text !== changed)
                                value = new DOMParser().parseFromString(changed, 'application/xml');
                        }
                    } catch (_) {
                        value = raw;
                    }
                    s.cache.set(k, value);
                    return value;
                },
            });
        }
    }
    let fetching = false,
        xhr = false;
    function rule(target, pattern, data) {
        const matches = requestMatches(pattern);
        if (target === 'fetch' && !fetching) {
            observeFetch();
            fetching = true;
        }
        if (target === 'xhr' && !xhr) {
            observeXhr();
            xhr = true;
        }
        rules[target].push({ ...data, matches });
    }
    for (const target of ['fetch', 'xhr']) {
        api.add('prevent-' + target, (pattern, body, config) => {
            if (pattern !== undefined) rule(target, pattern, { prevent: true, body, config });
        });
        api.add('trusted-replace-' + target + '-response', (pattern, replacement, request) =>
            rule(target, request, { change: replace(pattern, replacement) })
        );
        api.add('json-prune-' + target + '-response', (paths, required, request, caller) =>
            rule(target, request, { change: transformJson(paths, required), stack: caller })
        );
    }
    api.add('xml-prune', (selector, required, url) => {
        for (const target of ['fetch', 'xhr']) rule(target, url, { change: makeXml(selector, required) });
    });
    api.add('m3u-prune', (pattern, url) => {
        for (const target of ['fetch', 'xhr']) rule(target, url, { change: makePlaylist(pattern) });
    });
    if (api.plan.clean) {
        observeFetch();
        fetching = true;
        api.method('XMLHttpRequest.prototype.open', (fn, x, args, forward) => {
            const raw = String(args[1]);
            if (!raw.includes('?')) return forward();
            const url = new URL(raw, document.baseURI).href,
                next = api.clean(url, 'xhr', String(args[0]));
            if (!next || next === url) return forward();
            const copy = args.slice();
            copy[1] = next;
            return api.apply(fn, x, copy);
        });
    }
});

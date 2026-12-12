(function registerJsonFilters(api) {
    'use strict';
    const parse = JSON.parse,
        stringify = JSON.stringify;
    const safe = (key) => key !== '__proto__' && key !== 'constructor' && key !== 'prototype';
    const object = (v) => v !== null && typeof v === 'object';

    function split(text, separator) {
        let begin = 0,
            depth = 0,
            quote = '',
            escaped = false;
        const result = [];
        for (let i = 0; i < text.length; i++) {
            const ch = text[i];
            if (escaped) {
                escaped = false;
                continue;
            }
            if (ch === '\\') {
                escaped = true;
                continue;
            }
            if (quote) {
                if (ch === quote) quote = '';
                continue;
            }
            if (ch === '"' || ch === "'") {
                quote = ch;
                continue;
            }
            if (ch === '(' || ch === '[') depth++;
            if (ch === ')' || ch === ']') depth--;
            if (!depth && text.startsWith(separator, i)) {
                result.push(text.slice(begin, i));
                i += separator.length - 1;
                begin = i + 1;
            }
        }
        result.push(text.slice(begin));
        return result;
    }
    function endBracket(text, start) {
        let depth = 1,
            quote = '',
            escaped = false;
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
            if (c === '"' || c === "'") quote = c;
            else if (c === '[') depth++;
            else if (c === ']' && --depth === 0) return i;
        }
        return -1;
    }
    function tokenize(path) {
        const result = [];
        for (let i = 0; i < path.length; ) {
            if (path.startsWith('..', i)) {
                result.push('..');
                i += 2;
                continue;
            }
            if ('.@$'.includes(path[i])) {
                i++;
                continue;
            }
            if (path.startsWith('{-}', i)) {
                result.push('{-}');
                i += 3;
                continue;
            }
            if (path[i] === '[') {
                const end = endBracket(path, i);
                if (end < 0) throw new TypeError('Invalid property path');
                const item = path.slice(i + 1, end).trim();
                i = end + 1;
                if (item.startsWith('?(') && item.endsWith(')')) result.push({ filter: item.slice(2, -1) });
                else if (item === '-') result.push('[-]');
                else if (item === '' || item === '*') result.push('*');
                else result.push(item.replace(/^(['"])(.*)\1$/, '$2'));
            } else {
                const start = i;
                while (i < path.length && !'.['.includes(path[i])) i++;
                const key = path.slice(start, i);
                result.push(key === '{}' ? '*' : key);
            }
        }
        return result;
    }
    function children(node) {
        if (!object(node.v)) return [];
        return Object.keys(node.v)
            .filter(safe)
            .map((k) => ({ p: node.v, k, v: node.v[k] }));
    }
    function select(nodes, tokens, root) {
        for (let i = 0; i < tokens.length; i++) {
            const t = tokens[i],
                next = [];
            for (const n of nodes) {
                if (t === '..') {
                    const queue = [n],
                        seen = new WeakSet();
                    for (let j = 0; j < queue.length; j++) {
                        const item = queue[j];
                        if (!object(item.v) || seen.has(item.v)) continue;
                        seen.add(item.v);
                        next.push(item);
                        for (const child of children(item)) if (object(child.v)) queue.push(child);
                    }
                } else if (t === '*') next.push(...children(n));
                else if (t === '[-]' || t === '{-}') {
                    if ((t === '[-]') !== Array.isArray(n.v)) continue;
                    for (const child of children(n))
                        if (select([child], tokens.slice(i + 1), root).length) next.push(child);
                } else if (typeof t === 'object') {
                    for (const child of children(n)) if (condition(t.filter, child.v, root)) next.push(child);
                } else if (object(n.v) && safe(t) && Object.hasOwn(n.v, t))
                    next.push({ p: n.v, k: t, v: n.v[t] });
            }
            nodes = next;
            if (t === '[-]' || t === '{-}') break;
        }
        return nodes;
    }
    function values(text, current, root) {
        text = text.trim();
        if (text[0] === '@' || text[0] === '$') {
            const value = text[0] === '$' ? root : current;
            return select([{ p: null, k: '', v: value }], tokenize(text.slice(1)), root).map((n) => n.v);
        }
        try {
            return [parse(text)];
        } catch (_) {
            return [text.replace(/^'|'$/g, '')];
        }
    }
    function condition(text, current, root) {
        text = text.trim();
        let pieces = split(text, '||');
        if (pieces.length > 1) return pieces.some((v) => condition(v, current, root));
        pieces = split(text, '&&');
        if (pieces.length > 1) return pieces.every((v) => condition(v, current, root));
        if (text[0] === '(' && text.endsWith(')')) return condition(text.slice(1, -1), current, root);
        if (text[0] === '!') return !condition(text.slice(1), current, root);
        for (const op of ['!==', '===', '!=', '==', '*=', '^=', '$=', '>=', '<=', '>', '<']) {
            pieces = split(text, op);
            if (pieces.length !== 2) continue;
            const right = values(pieces[1], current, root);
            return values(pieces[0], current, root).some((a) =>
                right.some((b) => {
                    switch (op) {
                        case '!==':
                        case '!=':
                            return a !== b;
                        case '===':
                        case '==':
                            return a === b;
                        case '*=':
                            return typeof a === 'string' && a.includes(b);
                        case '^=':
                            return typeof a === 'string' && a.startsWith(b);
                        case '$=':
                            return typeof a === 'string' && a.endsWith(b);
                        case '>=':
                            return a >= b;
                        case '<=':
                            return a <= b;
                        case '>':
                            return a > b;
                        default:
                            return a < b;
                    }
                })
            );
        }
        return values(text, current, root).some((v) => !!v);
    }
    function targets(box, path) {
        if (path.startsWith('[?(')) {
            const end = endBracket(path, 0);
            if (end >= 0 && path[end + 1] === '$') {
                if (!condition(path.slice(3, end - 1), box.value, box.value)) return [];
                path = path.slice(end + 1);
            }
        }
        return select([{ p: box, k: 'value', v: box.value }], tokenize(path), box.value);
    }
    function transform(value, paths, required, operation) {
        if (!paths) return value;
        const box = { value };
        if (
            required &&
            !split(required, ' ')
                .filter(Boolean)
                .every((p) => targets(box, p).length)
        )
            return value;
        for (const path of split(paths, ' ').filter(Boolean)) {
            const hits = targets(box, path);
            if (operation.remove) {
                const arrays = new Map();
                for (const n of hits) {
                    if (Array.isArray(n.p)) {
                        if (!arrays.has(n.p)) arrays.set(n.p, new Set());
                        arrays.get(n.p).add(Number(n.k));
                    } else delete n.p[n.k];
                }
                for (const [arr, indices] of arrays)
                    for (const i of [...indices].sort((a, b) => b - a)) arr.splice(i, 1);
            } else {
                if (!hits.length && object(box.value) && /^[\w$.]+$/.test(path)) {
                    const parts = tokenize(path);
                    const k = parts.pop();
                    if (k && safe(k))
                        for (const obj of select([{ p: box, k: 'value', v: box.value }], parts, box.value))
                            if (object(obj.v)) obj.v[k] = operation.value;
                }
                for (const n of hits) n.p[n.k] = operation.value;
            }
        }
        return box.value;
    }
    function prune(value, paths, required) {
        return transform(value, paths, required, { remove: true });
    }
    function stringOrObject(input, operation) {
        if (object(input)) return operation(input);
        if (typeof input !== 'string') return input;
        try {
            return stringify(operation(parse(input)));
        } catch (_) {
            return input;
        }
    }
    api.json = { prune, parse, stringify, stringOrObject };
    api.add('json-prune', (paths, required, caller) => {
        for (const name of ['JSON.parse', 'Response.prototype.json'])
            api.method(name, (_fn, _self, _args, forward) => {
                const result = forward();
                if (!api.stack(caller)) return result;
                return result instanceof Promise
                    ? result.then((v) => prune(v, paths, required))
                    : prune(result, paths, required);
            });
    });
    api.add('evaldata-prune', (paths, required, caller) => {
        api.method('eval', (_fn, _self, _args, forward) => {
            const result = forward();
            return object(result) && api.stack(caller) ? prune(result, paths, required) : result;
        });
    });
    api.add('trusted-prune-inbound-object', (name, paths, required, caller) => {
        api.method(name, (fn, self, args, forward) => {
            if (!api.stack(caller) || !object(args[0])) return forward();
            const next = args.slice();
            next[0] = prune(next[0], paths, required);
            return api.apply(fn, self, next);
        });
    });
    api.add('trusted-json-set', (name, path, input, required, where = 'result', caller) => {
        const op = input === '$remove$' ? { remove: true } : { value: api.constant(input, true) };
        const change = (x) => stringOrObject(x, (v) => transform(v, path, required, op));
        api.method(name, (fn, self, args, forward) => {
            if (!api.stack(caller)) return forward();
            if (where.startsWith('arg:')) {
                const i = Number(where.slice(4));
                if (!Number.isInteger(i) || i < 0 || i >= args.length) return forward();
                const next = args.slice();
                next[i] = change(next[i]);
                return api.apply(fn, self, next);
            }
            const result = forward();
            return result instanceof Promise ? result.then(change) : change(result);
        });
    });
});

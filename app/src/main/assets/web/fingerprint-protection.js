(function (seed) {
    'use strict';

    function wrap(type, name, handle) {
        const prototype = type?.prototype;
        const property = prototype && Object.getOwnPropertyDescriptor(prototype, name);
        if (!property?.configurable || typeof property.value !== 'function') return;
        const original = property.value;
        Object.defineProperty(prototype, name, {
            ...property,
            value(...args) {
                return handle(this, args, original);
            },
        });
    }

    // The browser provides independent per-site keys. Use coordinates instead of a running
    // random sequence so overlapping reads of the same pixels agree.
    function mix(value) {
        value = Math.imul(value ^ (value >>> 16), 0x7feb352d);
        value = Math.imul(value ^ (value >>> 15), 0x846ca68b);
        return (value ^ (value >>> 16)) >>> 0;
    }

    function protectRow(data, start, left, y, width) {
        const row = mix(seed[0] ^ y);
        for (let x = (row - left) & 7; x < width; x += 8) {
            const i = start + 4 * x;
            if (data[i + 3] === 0) continue;
            const rgb = ((data[i] << 16) | (data[i + 1] << 8) | data[i + 2]) & 0xfefefe;
            if (rgb === 0 || rgb === 0xfefefe) continue;
            const bits = mix(row ^ seed[1] ^ rgb ^ Math.imul(left + x, 0x9e3779b1));
            const channel = i + (bits % 3);
            data[channel] = (data[channel] & 0xfe) | (bits >>> 31);
        }
    }

    function readImage(context, args, read) {
        const image = Reflect.apply(read, context, args);
        if (image.data.BYTES_PER_ELEMENT !== 1) return image;
        const [x, y, width, height] = args;
        const left = (x | 0) + Math.min(0, width | 0);
        const top = (y | 0) + Math.min(0, height | 0);
        for (let row = 0; row < image.height; row++) {
            protectRow(image.data, row * image.width * 4, left, top + row, image.width);
        }
        return image;
    }

    function canvasProtection(canvasType, contextType, offscreen) {
        if (!canvasType || !contextType) return;
        const read = contextType.prototype.getImageData;
        wrap(contextType, 'getImageData', readImage);

        // Encode from a temporary surface. Drawing and repeated exports never alter the source.
        function snapshot(canvas) {
            const { width, height } = canvas;
            if (!width || !height || width * height > 4096 * 1024) return canvas;
            try {
                const copy = offscreen ? new OffscreenCanvas(width, height) : document.createElement('canvas');
                if (!offscreen) {
                    copy.width = width;
                    copy.height = height;
                }
                const context = copy.getContext('2d', { willReadFrequently: true });
                context.drawImage(canvas, 0, 0);
                const pixels = readImage(context, [0, 0, width, height], read);
                context.putImageData(pixels, 0, 0);
                return copy;
            } catch (_) {
                // Let the original encoder enforce origin restrictions and report its own errors.
                return canvas;
            }
        }
        for (const name of offscreen ? ['convertToBlob'] : ['toDataURL', 'toBlob']) {
            wrap(canvasType, name, (canvas, args, encode) => Reflect.apply(encode, snapshot(canvas), args));
        }
    }

    canvasProtection(window.HTMLCanvasElement, window.CanvasRenderingContext2D, false);
    canvasProtection(window.OffscreenCanvas, window.OffscreenCanvasRenderingContext2D, true);

    function readPixels(gl, args, read) {
        const result = Reflect.apply(read, gl, args);
        const [x, y, width, height, format, type, data, offset = 0] = args;
        // Leave GPU buffers, picking operations and non-colour data alone.
        if (format !== gl.RGBA || type !== gl.UNSIGNED_BYTE || data?.BYTES_PER_ELEMENT !== 1 ||
            width * height < 16 || ![x, y, width, height, offset].every(Number.isSafeInteger) ||
            width <= 0 || height <= 0 || offset < 0 || gl.isContextLost()) return result;
        if (gl.getParameter(gl.READ_FRAMEBUFFER_BINDING ?? gl.FRAMEBUFFER_BINDING)) return result;
        const rowLength = gl.PACK_ROW_LENGTH ? gl.getParameter(gl.PACK_ROW_LENGTH) || width : width;
        const alignment = gl.getParameter(gl.PACK_ALIGNMENT);
        const stride = Math.ceil((rowLength * 4) / alignment) * alignment;
        const start = gl.PACK_SKIP_ROWS
            ? offset + gl.getParameter(gl.PACK_SKIP_ROWS) * stride + gl.getParameter(gl.PACK_SKIP_PIXELS) * 4
            : offset;
        if (start + (height - 1) * stride + width * 4 > data.length) return result;
        for (let row = 0; row < height; row++) {
            protectRow(data, start + row * stride, x, gl.drawingBufferHeight - 1 - y - row, width);
        }
        return result;
    }

    const debugRenderer = 'webgl_debug_renderer_info';
    for (const type of [window.WebGLRenderingContext, window.WebGL2RenderingContext]) {
        wrap(type, 'readPixels', readPixels);
        wrap(type, 'getExtension', (gl, args, get) => {
            if (typeof args[0] === 'string' && args[0].toLowerCase() === debugRenderer) return null;
            return Reflect.apply(get, gl, args);
        });
        wrap(type, 'getSupportedExtensions', (gl, args, list) => {
            const extensions = Reflect.apply(list, gl, args);
            return extensions && extensions.filter((name) => name.toLowerCase() !== debugRenderer);
        });
    }

    // Offline renders are delivered through both a promise and a completion event. Adjust a
    // buffer once, preserving writable channel views, copyFromChannel and real-time playback.
    const processed = new WeakSet();
    function protectAudio(buffer) {
        if (processed.has(buffer)) return buffer;
        processed.add(buffer);
        for (let c = 0; c < buffer.numberOfChannels; c++) {
            const samples = buffer.getChannelData(c);
            const key = mix(seed[2] ^ buffer.sampleRate ^ c);
            const gain = 1 - (mix(seed[3] ^ key ^ samples.length) / 0x100000000) * 0.0001;
            for (let i = 0; i < samples.length; i++) samples[i] *= gain;
        }
        return buffer;
    }
    wrap(window.OfflineAudioContext || window.webkitOfflineAudioContext, 'startRendering', (context, args, render) => {
        const result = Reflect.apply(render, context, args);
        context.addEventListener('complete', (event) => protectAudio(event.renderedBuffer), { capture: true, once: true });
        return result?.then ? result.then(protectAudio) : result;
    });
});

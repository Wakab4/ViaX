(function (api) {
    'use strict';
    if (!api.plan.webrtc) return;
    const visited = new WeakSet();
    const names = [
        'RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection', 'msRTCPeerConnection',
        'RTCSessionDescription', 'webkitRTCSessionDescription', 'mozRTCSessionDescription',
        'RTCIceCandidate', 'webkitRTCIceCandidate', 'mozRTCIceCandidate',
    ];
    function protect(frame) {
        try {
            if (visited.has(frame)) return;
            visited.add(frame);
            for (const name of names) {
                if (!(name in frame)) continue;
                const original = Object.getOwnPropertyDescriptor(frame, name);
                if (original && !original.configurable) continue;
                Object.defineProperty(frame, name, { value: undefined, writable: false, configurable: false });
            }
            const prototype = frame.HTMLIFrameElement && frame.HTMLIFrameElement.prototype;
            const property = prototype && Object.getOwnPropertyDescriptor(prototype, 'contentWindow');
            if (property && property.get && property.configurable) {
                Object.defineProperty(prototype, 'contentWindow', {
                    ...property,
                    get() {
                        const child = property.get.call(this);
                        if (child) protect(child);
                        return child;
                    },
                });
            }
        } catch (_) {
            // Cross-origin frames receive the document-start script in their own context.
        }
    }
    protect(window);
});

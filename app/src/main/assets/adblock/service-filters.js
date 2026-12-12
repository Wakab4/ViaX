(function registerServices(api) {
    'use strict';
    const noop = () => {},
        later = (fn) => setTimeout(fn, 0);
    function emitter(obj = {}) {
        const listeners = new Map();
        obj.addEventListener = (type, callback, _capture, scope) => {
            if (!listeners.has(type)) listeners.set(type, new Map());
            listeners.get(type).set(callback, scope || obj);
        };
        obj.removeEventListener = (type, callback) => listeners.get(type)?.delete(callback);
        obj.emit = (type, fields = {}) => {
            const event = Object.assign({ type, target: obj }, fields);
            for (const [fn, scope] of listeners.get(type) || []) {
                try {
                    fn.call(scope, event);
                } catch (_) {}
            }
        };
        return obj;
    }
    function fluent(obj, names) {
        for (const key of names.split(' ')) if (!(key in obj)) obj[key] = () => obj;
        return obj;
    }
    function commands(existing, run) {
        const queue = Array.isArray(existing) ? existing.slice() : [];
        const cmd = [];
        cmd.push = (...items) => {
            for (const item of items) {
                try {
                    run(item);
                } catch (_) {}
            }
            return 0;
        };
        later(() => cmd.push(...queue));
        return cmd;
    }
    api.add('amazon-apstag', () => {
        const old = window.apstag || {};
        const service = {
            init: noop,
            setDisplayBids: noop,
            targetingKeys: () => [],
            fetchBids: (_opts, done) => later(() => done?.([])),
        };
        service._Q = commands(old._Q, (entry) => {
            const fn = entry?.[0] === 'f' ? service.fetchBids : service.init;
            fn(...(entry?.[1] || []));
        });
        window.apstag = service;
    });
    api.add('googlesyndication-adsbygoogle', () => {
        const previous = window.adsbygoogle;
        const complete = () => {
            for (const el of document.querySelectorAll('ins.adsbygoogle:not([data-adsbygoogle-status])')) {
                el.setAttribute('data-adsbygoogle-status', 'done');
                el.setAttribute('data-ad-status', 'unfilled');
            }
        };
        const queue = commands(previous, complete);
        queue.loaded = true;
        window.adsbygoogle = queue;
        later(complete);
    });
    api.add('googletagservices-gpt', () => {
        const old = window.googletag || {},
            slots = [];
        const pub = fluent(
            emitter(),
            'clear clearCategoryExclusions clearTargeting collapseEmptyDivs disableInitialLoad enableAsyncRendering enableLazyLoad enableSingleRequest enableSyncRendering enableVideoAds set setCategoryExclusion setCentering setCookieOptions setForceSafeFrame setLocation setPrivacySettings setPublisherProvidedId setRequestNonPersonalizedAds setSafeFrameConfig setTargeting setVideoContent'
        );
        const render = (slot) =>
            later(() => {
                for (const type of ['slotRequested', 'slotResponseReceived', 'slotRenderEnded', 'slotOnload'])
                    pub.emit(type, { slot, isEmpty: true, size: null, creativeId: null, lineItemId: null });
            });
        pub.getSlots = () => slots.slice();
        pub.getTargeting = pub.getTargetingKeys = pub.getAttributes = () => [];
        pub.refresh = (list) => (list || slots).forEach(render);
        pub.getName = () => 'publisher_ads';
        pub.isInitialLoadDisabled = () => false;
        const service = {
            apiReady: true,
            pubadsReady: true,
            pubads: () => pub,
            companionAds: () => pub,
            content: () => pub,
            enableServices: noop,
            setConfig: noop,
            getConfig: () => ({}),
            getVersion: () => '1.0',
            openConsole: noop,
            disablePublisherConsole: noop,
            enums: {
                OutOfPageFormat: { BOTTOM_ANCHOR: 1, TOP_ANCHOR: 2, INTERSTITIAL: 3, REWARDED: 4 },
                TrafficSource: { ORGANIC: 1, PURCHASED: 2 },
            },
        };
        function defineSlot(path, sizes, id) {
            const element = String(id || 'gpt-slot-' + slots.length);
            const slot = fluent(
                {
                    getAdUnitPath: () => path,
                    getSlotElementId: () => element,
                    getHtml: () => '',
                    getSizes: () => sizes || [],
                    getServices: () => [pub],
                    getTargeting: () => [],
                    getTargetingKeys: () => [],
                    getResponseInformation: () => null,
                    getSlotId: () => ({ getDomId: () => element, getName: () => path }),
                },
                'addService clearCategoryExclusions clearTargeting defineSizeMapping set setCategoryExclusion setClickUrl setCollapseEmptyDiv setConfig setForceSafeFrame setSafeFrameConfig setTargeting'
            );
            slots.push(slot);
            return slot;
        }
        service.defineSlot = defineSlot;
        service.defineOutOfPageSlot = (path, id) => defineSlot(path, [], id);
        service.destroySlots = (list) => {
            for (const slot of list || slots.slice()) {
                const i = slots.indexOf(slot);
                if (i >= 0) slots.splice(i, 1);
            }
            return true;
        };
        service.display = (id) => {
            const slot = typeof id === 'object' ? id : slots.find((s) => s.getSlotElementId() === id);
            if (slot) render(slot);
        };
        service.sizeMapping = () => {
            const entries = [];
            return {
                addSize(view, size) {
                    entries.push([view, size]);
                    return this;
                },
                build: () => entries,
            };
        };
        service.cmd = commands(old.cmd, (fn) => {
            if (typeof fn === 'function') fn();
        });
        window.googletag = service;
    });
    function googleRoot() {
        window.google ||= {};
        return (window.google.ima ||= {});
    }
    api.add('google-ima3', () => {
        const ima = googleRoot();
        function Settings() {
            fluent(
                this,
                'setAutoPlayAdBreaks setCompanionBackfill setDisableCustomPlaybackForIOS10Plus setFeatureFlags setLocale setNumRedirects setPlayerType setPlayerVersion setPpid setVpaidMode setCookiesEnabled setSessionId'
            );
        }
        Settings.VpaidMode = { DISABLED: 0, ENABLED: 1, INSECURE: 2 };
        function Container() {
            this.initialize = noop;
            this.destroy = noop;
        }
        function Request() {
            fluent(this, 'setAdWillAutoPlay setAdWillPlayMuted setContinuousPlayback');
        }
        function Loader() {
            emitter(this);
            this.getSettings = () => ima.settings;
            this.contentComplete = noop;
            this.destroy = noop;
            this.requestAds = (_req, context) =>
                later(() =>
                    this.emit('adError', {
                        getUserRequestContext: () => context,
                        getError: () => ({
                            getErrorCode: () => 303,
                            getMessage: () => 'No ads available',
                            getType: () => 'adLoadError',
                            toString: () => 'No ads available',
                        }),
                    })
                );
        }
        function Manager() {
            emitter(this);
            fluent(this, 'init resize pause resume stop destroy skip setVolume');
            this.start = () => later(() => this.emit('allAdsCompleted'));
            this.getCuePoints = () => [];
            this.getRemainingTime = () => 0;
        }
        const types = {};
        for (const key of [
            'AD_BREAK_READY',
            'AD_BUFFERING',
            'AD_CAN_PLAY',
            'ALL_ADS_COMPLETED',
            'CLICK',
            'COMPLETE',
            'CONTENT_PAUSE_REQUESTED',
            'CONTENT_RESUME_REQUESTED',
            'DURATION_CHANGE',
            'FIRST_QUARTILE',
            'IMPRESSION',
            'INTERACTION',
            'LINEAR_CHANGED',
            'LOADED',
            'LOG',
            'MIDPOINT',
            'PAUSED',
            'RESUMED',
            'SKIPPABLE_STATE_CHANGED',
            'SKIPPED',
            'STARTED',
            'THIRD_QUARTILE',
            'USER_CLOSE',
            'VOLUME_CHANGED',
            'VOLUME_MUTED',
        ])
            types[key] = key.toLowerCase().replace(/_([a-z])/g, (_, c) => c.toUpperCase());
        Object.assign(ima, {
            AdDisplayContainer: Container,
            AdsLoader: Loader,
            AdsRequest: Request,
            AdsManager: Manager,
            AdsRenderingSettings: function () {},
            ImaSdkSettings: Settings,
            settings: new Settings(),
            AdEvent: { Type: types },
            AdErrorEvent: { Type: { AD_ERROR: 'adError' } },
            AdsManagerLoadedEvent: { Type: { ADS_MANAGER_LOADED: 'adsManagerLoaded' } },
            ViewMode: { NORMAL: 'normal', FULLSCREEN: 'fullscreen' },
            UiElements: { COUNTDOWN: 'countdown', AD_ATTRIBUTION: 'adAttribution' },
            AdError: {
                Type: { AD_LOAD: 'adLoadError', AD_PLAY: 'adPlayError' },
                ErrorCode: { VAST_NO_ADS_AFTER_WRAPPER: 303 },
            },
            getSdkVersion: () => '3.0.0',
        });
    });
    api.add('google-ima3-dai', () => {
        const ima = googleRoot();
        ima.dai ||= {};
        function StreamManager() {
            emitter(this);
            fluent(this, 'reset processMetadata onTimedMetadata setClickElement replaceAdTagParameters');
            this.streamTimeForContentTime = this.contentTimeForStreamTime = (t) => t;
            this.requestStream = (req) =>
                later(() =>
                    this.emit('error', {
                        getStreamData: () => ({ errorMessage: 'No ad stream', url: req?.streamUrl || '' }),
                    })
                );
        }
        ima.dai.api = {
            StreamManager,
            StreamRequest: function () {},
            LiveStreamRequest: function () {},
            VODStreamRequest: function () {},
            StreamEvent: {
                Type: {
                    LOADED: 'loaded',
                    ERROR: 'error',
                    AD_BREAK_STARTED: 'adBreakStarted',
                    AD_BREAK_ENDED: 'adBreakEnded',
                    STARTED: 'started',
                    COMPLETE: 'complete',
                },
            },
            UiSettings: function () {},
        };
    });
    function antiAdblockApi() {
        function Detector() {
            this.onDetected = () => this;
            this.onNotDetected = (callback) => {
                if (typeof callback === 'function') later(callback);
                return this;
            };
            this.on = (detected, callback) =>
                detected ? this.onDetected(callback) : this.onNotDetected(callback);
            fluent(this, 'setOption check clearEvent emitEvent');
        }
        window.BlockAdBlock = window.FuckAdBlock = Detector;
        window.blockAdBlock = window.fuckAdBlock = new Detector();
    }
    api.add('prevent-fab-3.2.0', antiAdblockApi);
    api.add('prevent-bab', antiAdblockApi);
    api.add('prevent-popads-net', () => {
        for (const key of ['PopAds', 'popns']) {
            const d = Object.getOwnPropertyDescriptor(window, key);
            if (!d || d.configurable)
                Object.defineProperty(window, key, {
                    configurable: true,
                    get: () => undefined,
                    set: () => {
                        throw new ReferenceError('Blocked advertising script');
                    },
                });
        }
    });
    api.add('gemius', () => {
        for (const n of [
            'gemius_hit',
            'gemius_event',
            'gemius_hcconn',
            'gemius_hcconn2',
            'pp_gemius_hit',
            'pp_gemius_event',
            'pp_gemius_hcconn',
            'gemius_shcconn',
        ])
            window[n] = noop;
        window.GemiusPlayer = function () {
            fluent(this, 'setVideoObject newProgram programEvent newAd adEvent dispose');
        };
    });
    api.add('prebid-ads', () => {
        const pb = window.pbjs || {};
        Object.assign(pb, {
            libLoaded: true,
            addAdUnits: noop,
            removeAdUnit: noop,
            setConfig: noop,
            getConfig: () => ({}),
            getBidResponses: () => ({}),
            getAllWinningBids: () => [],
            setTargetingForGPTAsync: noop,
            onEvent: noop,
            offEvent: noop,
            requestBids: (opts) => later(() => opts?.bidsBackHandler?.({}, false)),
        });
        pb.que = commands(pb.que, (fn) => fn?.());
        pb.cmd = pb.que;
        window.pbjs = pb;
    });
    api.add('google-analytics', () => {
        const name = typeof window.GoogleAnalyticsObject === 'string' ? window.GoogleAnalyticsObject : 'ga',
            old = window[name];
        const tracker = { get: () => undefined, set: noop, send: noop };
        function ga(...args) {
            if (typeof args[0] === 'function') later(() => args[0](tracker));
            for (const value of args) if (typeof value?.hitCallback === 'function') later(value.hitCallback);
        }
        ga.getAll = () => [tracker];
        ga.getByName = ga.create = () => tracker;
        ga.remove = noop;
        ga.loaded = true;
        ga.l = Date.now();
        window[name] = ga;
        for (const args of old?.q || []) ga(...args);
    });
});

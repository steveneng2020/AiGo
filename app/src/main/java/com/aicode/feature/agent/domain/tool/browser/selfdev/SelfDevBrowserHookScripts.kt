package com.aicode.feature.agent.domain.tool.browser.selfdev

internal object SelfDevBrowserHookScripts {
    const val REALTIME_HOOK_FLAG = "__aigoRealtimeHookInstalled"

    fun realtimeHookScript(): String = """
        (function(){
            try {
                if (window.$REALTIME_HOOK_FLAG) return;
                window.$REALTIME_HOOK_FLAG = true;
                function __aigoRealtimeReport(kind, url, event, status, eventName, error) {
                    try {
                        var bridge = window.__browserBridge__;
                        if (bridge && typeof bridge.traceRealtime === 'function') {
                            bridge.traceRealtime(kind, url || '', event || '', status || 0, eventName || '', error || '');
                        }
                    } catch (e) {}
                }
                function __aigoCopyStatics(target, source, names) {
                    try {
                        for (var i = 0; i < names.length; i++) {
                            var n = names[i];
                            if (source[n] !== undefined) {
                                try { target[n] = source[n]; } catch (e) {}
                            }
                        }
                    } catch (e) {}
                }
                var OrigWebSocket = window.WebSocket;
                if (typeof OrigWebSocket === 'function') {
                    var HookedWebSocket = function(url, protocols) {
                        var ws = protocols === undefined ? new OrigWebSocket(url) : new OrigWebSocket(url, protocols);
                        var wsUrl = String(url || '');
                        try {
                            ws.addEventListener('open', function() {
                                __aigoRealtimeReport('WS', wsUrl, 'open', ws.readyState || 0, '', '');
                            });
                            ws.addEventListener('message', function() {
                                __aigoRealtimeReport('WS', wsUrl, 'message', ws.readyState || 0, '', '');
                            });
                            ws.addEventListener('error', function() {
                                __aigoRealtimeReport('WS', wsUrl, 'error', ws.readyState || 0, '', 'ws-error');
                            });
                            ws.addEventListener('close', function(ev) {
                                var code = ev && ev.code ? ev.code : 0;
                                __aigoRealtimeReport('WS', wsUrl, 'close', ws.readyState || 0, '', code ? ('code=' + code) : '');
                            });
                        } catch (e) {}
                        return ws;
                    };
                    HookedWebSocket.prototype = OrigWebSocket.prototype;
                    __aigoCopyStatics(HookedWebSocket, OrigWebSocket, ['CONNECTING', 'OPEN', 'CLOSING', 'CLOSED']);
                    try { window.WebSocket = HookedWebSocket; } catch (e) {}
                }
                var OrigEventSource = window.EventSource;
                if (typeof OrigEventSource === 'function') {
                    var HookedEventSource = function(url, config) {
                        var es = config === undefined ? new OrigEventSource(url) : new OrigEventSource(url, config);
                        var esUrl = String(url || '');
                        try {
                            es.addEventListener('open', function() {
                                __aigoRealtimeReport('SSE', esUrl, 'open', es.readyState || 0, '', '');
                            });
                            es.addEventListener('message', function(ev) {
                                var name = (ev && ev.type) ? ev.type : 'message';
                                __aigoRealtimeReport('SSE', esUrl, 'message', es.readyState || 0, name, '');
                            });
                            es.addEventListener('error', function() {
                                __aigoRealtimeReport('SSE', esUrl, 'error', es.readyState || 0, '', 'sse-error');
                            });
                        } catch (e) {}
                        return es;
                    };
                    HookedEventSource.prototype = OrigEventSource.prototype;
                    __aigoCopyStatics(HookedEventSource, OrigEventSource, ['CONNECTING', 'OPEN', 'CLOSED']);
                    try { window.EventSource = HookedEventSource; } catch (e) {}
                }
            } catch (e) {}
        })();
    """.trimIndent()

    fun userScriptInjectionScript(js: String): String =
        "(function(){try{\n$js\n}catch(e){}})();"
}

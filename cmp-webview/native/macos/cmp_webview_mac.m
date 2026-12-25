#import "../include/cmp_webview.h"

#import <Cocoa/Cocoa.h>
#import <QuartzCore/QuartzCore.h>
#import <WebKit/WebKit.h>
#import <objc/runtime.h>
#import <stdlib.h>
#import <string.h>
#import <math.h>

#ifndef JAWT_MACOSX_USE_CALAYER
#define JAWT_MACOSX_USE_CALAYER 0x80000000
#endif

@protocol CmpJAWTSurfaceLayers
@property(readwrite, retain) CALayer *layer;
@property(readonly) CALayer *windowLayer;
@end

@class CmpNavDelegate;

struct cmp_webview {
    void *webView;   /* WKWebView *, retained */
    void *delegate;  /* CmpNavDelegate *, retained */
    void *hostView;  /* NSView *, retained */
    cmp_event_cb cb;
    cmp_nav_cb nav_cb;
    void *user;
    int host_is_awt;
    int attached;
    int last_x;
    int last_y;
    int last_w;
    int last_h;
    void *frameObserver; /* NSNotification observer, retained */
    int underlay;
    void *containerView; /* CmpUnderlayContainerView *, retained */
    void *metalLayer;    /* CAMetalLayer *, retained */
    void *keyMonitor;    /* NSEvent local monitor, retained */
    int webview_focused;
    int last_click_count;
    int last_click_button;
    double last_click_time;
    int last_click_x;
    int last_click_y;
};

static WKWebView *wv(cmp_webview *view) {
    return view ? (__bridge WKWebView *)view->webView : nil;
}

static CmpNavDelegate *del(cmp_webview *view) {
    return view ? (__bridge CmpNavDelegate *)view->delegate : nil;
}

static NSView *host_view(cmp_webview *view) {
    return view ? (__bridge NSView *)view->hostView : nil;
}

static void run_on_main_sync(void (^block)(void)) {
    if ([NSThread isMainThread]) {
        block();
    } else {
        dispatch_sync(dispatch_get_main_queue(), block);
    }
}

static void run_on_main_async(void (^block)(void)) {
    if ([NSThread isMainThread]) {
        block();
    } else {
        dispatch_async(dispatch_get_main_queue(), block);
    }
}

static char *dup_utf8(NSString *value) {
    if (!value) return strdup("");
    const char *utf8 = value.UTF8String;
    return strdup(utf8 ? utf8 : "");
}

static NSString *js_result_string(id result) {
    if (!result || result == [NSNull null]) return @"null";
    if ([result isKindOfClass:[NSString class]]) return (NSString *)result;
    if ([result isKindOfClass:[NSNumber class]]) return [(NSNumber *)result stringValue];
    if ([NSJSONSerialization isValidJSONObject:result]) {
        NSData *data = [NSJSONSerialization dataWithJSONObject:result options:0 error:nil];
        if (data) {
            NSString *json = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
            if (json) return json;
        }
    }
    return [result description] ?: @"null";
}

static void emit_event(cmp_webview *view, const char *type, NSString *payload) {
    if (view && view->cb) {
        view->cb(view->user, type, payload ? payload.UTF8String : "");
    }
}

static void emit_history(cmp_webview *view) {
    WKWebView *webView = wv(view);
    if (!webView) return;
    emit_event(view, "history",
               [NSString stringWithFormat:@"%d|%d", webView.canGoBack ? 1 : 0, webView.canGoForward ? 1 : 0]);
}

static NSString *escape_js_name(const char *name) {
    NSString *raw = name ? [NSString stringWithUTF8String:name] : @"";
    raw = [raw stringByReplacingOccurrencesOfString:@"\\" withString:@"\\\\"];
    raw = [raw stringByReplacingOccurrencesOfString:@"'" withString:@"\\'"];
    return raw;
}

static NSString *handler_script(const char *name) {
    NSString *escaped = escape_js_name(name);
    return [NSString stringWithFormat:
            @"(function(){var n='%@';if(!window[n])window[n]={};"
            "window[n].postMessage=function(m){var p=(typeof m==='string')?m:JSON.stringify(m);"
            "if(window.webkit&&window.webkit.messageHandlers&&window.webkit.messageHandlers[n]){"
            "window.webkit.messageHandlers[n].postMessage(p);}};})();",
            escaped];
}

static NSView *container_view(cmp_webview *view) {
    return view ? (__bridge NSView *)view->containerView : nil;
}

static void install_key_monitor(cmp_webview *view);

static CALayer *find_metal_layer(CALayer *layer) {
    if (!layer) return nil;
    if ([layer isKindOfClass:[CAMetalLayer class]]) return layer;
    const char *cls = class_getName(object_getClass(layer));
    if (cls && (strstr(cls, "Metal") != NULL || strstr(cls, "AWTMetal") != NULL)) {
        return layer;
    }
    for (CALayer *child in layer.sublayers) {
        CALayer *found = find_metal_layer(child);
        if (found) return found;
    }
    return nil;
}

static CALayer *metal_layer_for_host(NSView *host) {
    if (!host) return nil;
    CALayer *found = find_metal_layer(host.layer);
    if (found) return found;
    NSView *content = host.window.contentView;
    if (content && content != host) {
        found = find_metal_layer(content.layer);
        if (found) return found;
    }
    return nil;
}

static void make_metal_layer_transparent(CALayer *layer) {
    if (!layer) return;
    layer.opaque = NO;
    if ([layer isKindOfClass:[CAMetalLayer class]]) {
        CAMetalLayer *metal = (CAMetalLayer *)layer;
        metal.opaque = NO;
        CGFloat transparent[] = {0.0, 0.0, 0.0, 0.0};
        CGColorSpaceRef space = CGColorSpaceCreateDeviceRGB();
        CGColorRef clear = CGColorCreate(space, transparent);
        metal.backgroundColor = clear;
        CGColorRelease(clear);
        CGColorSpaceRelease(space);
    }
}

static void order_container_below_metal(cmp_webview *view) {
    NSView *container = container_view(view);
    NSView *host = host_view(view);
    if (!container || !host) return;
    CALayer *metal = view->metalLayer ? (__bridge CALayer *)view->metalLayer : metal_layer_for_host(host);
    if (metal && !view->metalLayer) {
        view->metalLayer = (void *)CFBridgingRetain(metal);
    }
    make_metal_layer_transparent(metal);
    [host setWantsLayer:YES];
    if (container.layer && metal && container.layer.superlayer &&
        container.layer.superlayer == metal.superlayer) {
        [metal.superlayer insertSublayer:container.layer below:metal];
    } else if (container.layer) {
        container.layer.zPosition = metal ? (metal.zPosition - 1.0) : -1.0;
        if (metal) metal.zPosition = MAX(metal.zPosition, 0.0);
    }
}

/*
 * Underlay container. hitTest: returns nil so AppKit never delivers mouse events to the
 * visually underlying WKWebView. Compose owns hit-testing: overlays drawn after WebSurface
 * receive the event, and an uncovered WebSurface forwards the matching pointer into WKWebView.
 */
@interface CmpUnderlayContainerView : NSView
@end

@implementation CmpUnderlayContainerView
- (BOOL)isFlipped {
    return YES;
}
- (NSView *)hitTest:(NSPoint)point {
    (void)point;
    return nil;
}
- (BOOL)acceptsFirstResponder {
    return NO;
}
@end

static void apply_underlay_frame(cmp_webview *view) {
    WKWebView *webView = wv(view);
    NSView *host = host_view(view);
    NSView *container = container_view(view);
    if (!webView || !host || !container) return;
    int w = view->last_w;
    int h = view->last_h;
    if (w <= 0 || h <= 0) {
        container.hidden = YES;
        webView.hidden = YES;
        container.frame = NSMakeRect(0, 0, 0, 0);
        webView.frame = NSMakeRect(0, 0, 0, 0);
        return;
    }
    NSRect bounds = host.bounds;
    CGFloat y = host.isFlipped ? (bounds.origin.y + (CGFloat)view->last_y)
                               : (bounds.origin.y + bounds.size.height - (CGFloat)view->last_y - (CGFloat)h);
    container.hidden = NO;
    webView.hidden = NO;
    container.frame = NSMakeRect(bounds.origin.x + (CGFloat)view->last_x, y, (CGFloat)w, (CGFloat)h);
    webView.frame = container.bounds;
    order_container_below_metal(view);
}

static void apply_frame(cmp_webview *view) {
    if (view && view->underlay) {
        apply_underlay_frame(view);
        return;
    }
    WKWebView *webView = wv(view);
    NSView *host = host_view(view);
    if (!webView || !host) return;
    int w = view->last_w;
    int h = view->last_h;
    if (w <= 0 || h <= 0) {
        webView.hidden = YES;
        webView.frame = NSMakeRect(0, 0, 0, 0);
        return;
    }
    webView.hidden = NO;
    NSRect bounds = host.bounds;
    CGFloat y = host.isFlipped ? (bounds.origin.y + (CGFloat)view->last_y)
                               : (bounds.origin.y + bounds.size.height - (CGFloat)view->last_y - (CGFloat)h);
    webView.frame = NSMakeRect(bounds.origin.x + (CGFloat)view->last_x, y, (CGFloat)w, (CGFloat)h);
}

static void stop_observing_host_frame(cmp_webview *view) {
    if (!view || !view->frameObserver) return;
    id observer = (__bridge id)view->frameObserver;
    [[NSNotificationCenter defaultCenter] removeObserver:observer];
    CFBridgingRelease(view->frameObserver);
    view->frameObserver = NULL;
}

static void observe_host_frame(cmp_webview *view, NSView *hostView) {
    stop_observing_host_frame(view);
    if (!view || !hostView) return;
    [hostView setPostsFrameChangedNotifications:YES];
    /* Capture the cmp_webview pointer; the observer is removed before the view is freed. */
    cmp_webview *owner = view;
    id observer = [[NSNotificationCenter defaultCenter]
        addObserverForName:NSViewFrameDidChangeNotification
                    object:hostView
                     queue:[NSOperationQueue mainQueue]
                usingBlock:^(NSNotification *note) {
                    (void)note;
                    if (owner->attached) apply_frame(owner);
                }];
    view->frameObserver = (void *)CFBridgingRetain(observer);
}

@interface CmpNavDelegate : NSObject <WKNavigationDelegate, WKScriptMessageHandler>
@property(nonatomic, assign) cmp_webview *owner;
@end

@implementation CmpNavDelegate
- (void)webView:(WKWebView *)webView didStartProvisionalNavigation:(WKNavigation *)navigation {
    (void)navigation;
    emit_event(self.owner, "loading", @"1|0.1");
    emit_event(self.owner, "url", webView.URL.absoluteString);
    emit_history(self.owner);
}
- (void)webView:(WKWebView *)webView didCommitNavigation:(WKNavigation *)navigation {
    (void)navigation;
    emit_event(self.owner, "url", webView.URL.absoluteString);
    emit_event(self.owner, "loading", @"1|0.5");
}
- (void)webView:(WKWebView *)webView didFinishNavigation:(WKNavigation *)navigation {
    (void)navigation;
    emit_event(self.owner, "url", webView.URL.absoluteString);
    emit_event(self.owner, "title", webView.title);
    emit_event(self.owner, "loading", @"0|1");
    emit_history(self.owner);
}
- (void)webView:(WKWebView *)webView didFailNavigation:(WKNavigation *)navigation withError:(NSError *)error {
    (void)navigation;
    NSString *payload = [NSString stringWithFormat:@"%@|%ld|%@",
                         webView.URL.absoluteString ?: @"", (long)error.code,
                         error.localizedDescription ?: @"load failed"];
    emit_event(self.owner, "error", payload);
    emit_event(self.owner, "loading", @"0|1");
}
- (void)webView:(WKWebView *)webView didFailProvisionalNavigation:(WKNavigation *)navigation withError:(NSError *)error {
    [self webView:webView didFailNavigation:navigation withError:error];
}
- (void)webView:(WKWebView *)webView
    decidePolicyForNavigationAction:(WKNavigationAction *)navigationAction
                    decisionHandler:(void (^)(WKNavigationActionPolicy))decisionHandler {
    (void)webView;
    NSString *url = navigationAction.request.URL.absoluteString ?: @"";
    int allow = 1;
    if (self.owner && self.owner->nav_cb) {
        allow = self.owner->nav_cb(self.owner->user, url.UTF8String ? url.UTF8String : "");
    }
    decisionHandler(allow ? WKNavigationActionPolicyAllow : WKNavigationActionPolicyCancel);
}
- (void)userContentController:(WKUserContentController *)userContentController
      didReceiveScriptMessage:(WKScriptMessage *)message {
    (void)userContentController;
    NSString *name = message.name ?: @"cmpWebView";
    NSString *body = nil;
    if ([message.body isKindOfClass:[NSString class]]) {
        body = (NSString *)message.body;
    } else {
        body = js_result_string(message.body);
    }
    emit_event(self.owner, "jsmessage", [NSString stringWithFormat:@"%@|%@", name, body ?: @""]);
}
@end

static void ensure_appkit(void) {
    [NSApplication sharedApplication];
}

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    __block cmp_webview *view = NULL;
    run_on_main_sync(^{
        ensure_appkit();
        view = calloc(1, sizeof(cmp_webview));
        view->cb = cb;
        view->user = user;
        view->last_w = 800;
        view->last_h = 600;

        WKWebViewConfiguration *config = [[WKWebViewConfiguration alloc] init];
        config.preferences.javaScriptEnabled = YES;
        CmpNavDelegate *delegate = [[CmpNavDelegate alloc] init];
        delegate.owner = view;
        WKWebView *webView = [[WKWebView alloc] initWithFrame:NSMakeRect(0, 0, 800, 600) configuration:config];
        webView.navigationDelegate = delegate;
        webView.autoresizingMask = NSViewNotSizable;
        webView.hidden = YES;
        [config.userContentController addScriptMessageHandler:delegate name:@"cmpWebView"];

        view->webView = (void *)CFBridgingRetain(webView);
        view->delegate = (void *)CFBridgingRetain(delegate);
    });
    return view;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    if (view) view->nav_cb = cb;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    run_on_main_sync(^{
        WKWebView *webView = wv(view);
        CmpNavDelegate *delegate = del(view);
        if (webView) {
            [webView stopLoading];
            webView.navigationDelegate = nil;
            [webView.configuration.userContentController removeAllUserScripts];
            [webView.configuration.userContentController removeScriptMessageHandlerForName:@"cmpWebView"];
            [webView removeFromSuperview];
        }
        if (delegate) delegate.owner = NULL;
        stop_observing_host_frame(view);
        if (view->keyMonitor) {
            [NSEvent removeMonitor:(__bridge id)view->keyMonitor];
            CFBridgingRelease(view->keyMonitor);
            view->keyMonitor = NULL;
        }
        if (view->containerView) {
            NSView *container = (__bridge NSView *)view->containerView;
            [container removeFromSuperview];
            CFBridgingRelease(view->containerView);
            view->containerView = NULL;
        }
        if (view->metalLayer) {
            CFBridgingRelease(view->metalLayer);
            view->metalLayer = NULL;
        }
        if (view->hostView) {
            CFBridgingRelease(view->hostView);
            view->hostView = NULL;
        }
        if (view->webView) {
            CFBridgingRelease(view->webView);
            view->webView = NULL;
        }
        if (view->delegate) {
            CFBridgingRelease(view->delegate);
            view->delegate = NULL;
        }
        free(view);
    });
}

static NSMutableURLRequest *request_with_headers(NSString *urlString, const char *headers) {
    NSURL *nsurl = [NSURL URLWithString:urlString];
    if (!nsurl) return nil;
    NSMutableURLRequest *request = [NSMutableURLRequest requestWithURL:nsurl];
    if (headers && headers[0]) {
        NSString *all = [NSString stringWithUTF8String:headers];
        for (NSString *line in [all componentsSeparatedByString:@"\n"]) {
            NSRange sep = [line rangeOfString:@":"];
            if (sep.location == NSNotFound) continue;
            NSString *key = [[line substringToIndex:sep.location]
                stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
            NSString *value = [[line substringFromIndex:sep.location + 1]
                stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
            if (key.length) [request setValue:value forHTTPHeaderField:key];
        }
    }
    return request;
}

void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers) {
    if (!view) return;
    char *url_copy = strdup(url ? url : "about:blank");
    char *headers_copy = headers ? strdup(headers) : NULL;
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        if (webView) {
            NSString *urlString = [NSString stringWithUTF8String:url_copy] ?: @"about:blank";
            NSMutableURLRequest *request = request_with_headers(urlString, headers_copy);
            if (request) [webView loadRequest:request];
        }
        free(url_copy);
        free(headers_copy);
    });
}

void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url) {
    if (!view) return;
    char *html_copy = strdup(html ? html : "");
    char *base_copy = base_url ? strdup(base_url) : NULL;
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        if (webView) {
            NSString *htmlString = [NSString stringWithUTF8String:html_copy] ?: @"";
            NSURL *base = nil;
            if (base_copy) {
                base = [NSURL URLWithString:[NSString stringWithUTF8String:base_copy]];
            }
            [webView loadHTMLString:htmlString baseURL:base];
        }
        free(html_copy);
        free(base_copy);
    });
}

void cmp_webview_go_back(cmp_webview *view) {
    if (!view) return;
    run_on_main_async(^{ [wv(view) goBack]; });
}
void cmp_webview_go_forward(cmp_webview *view) {
    if (!view) return;
    run_on_main_async(^{ [wv(view) goForward]; });
}
void cmp_webview_reload(cmp_webview *view) {
    if (!view) return;
    run_on_main_async(^{ [wv(view) reload]; });
}
void cmp_webview_stop(cmp_webview *view) {
    if (!view) return;
    run_on_main_async(^{ [wv(view) stopLoading]; });
}

void cmp_webview_eval(cmp_webview *view, const char *script, int request_id) {
    if (!view) return;
    char *script_copy = strdup(script ? script : "");
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        if (!webView) {
            free(script_copy);
            return;
        }
        NSString *js = [NSString stringWithUTF8String:script_copy] ?: @"";
        [webView evaluateJavaScript:js
                  completionHandler:^(id result, NSError *error) {
                      NSString *payload;
                      if (error) {
                          payload = [NSString stringWithFormat:@"%d|E|%@", request_id,
                                     error.localizedDescription ?: @"eval failed"];
                      } else {
                          payload = [NSString stringWithFormat:@"%d|S|%@", request_id, js_result_string(result)];
                      }
                      emit_event(view, "jsresult", payload);
                  }];
        free(script_copy);
    });
}

void cmp_webview_add_js_handler(cmp_webview *view, const char *name) {
    if (!view || !name) return;
    char *name_copy = strdup(name);
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        CmpNavDelegate *delegate = del(view);
        if (webView && delegate && name_copy[0]) {
            NSString *nsName = [NSString stringWithUTF8String:name_copy];
            WKUserContentController *controller = webView.configuration.userContentController;
            [controller removeScriptMessageHandlerForName:nsName];
            [controller addScriptMessageHandler:delegate name:nsName];
            WKUserScript *script = [[WKUserScript alloc] initWithSource:handler_script(name_copy)
                                                         injectionTime:WKUserScriptInjectionTimeAtDocumentEnd
                                                      forMainFrameOnly:YES];
            [controller addUserScript:script];
            [webView evaluateJavaScript:handler_script(name_copy) completionHandler:nil];
        }
        free(name_copy);
    });
}

void cmp_webview_remove_js_handler(cmp_webview *view, const char *name) {
    if (!view || !name) return;
    char *name_copy = strdup(name);
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        if (webView && name_copy[0]) {
            NSString *nsName = [NSString stringWithUTF8String:name_copy];
            [webView.configuration.userContentController removeScriptMessageHandlerForName:nsName];
        }
        free(name_copy);
    });
}

/* Resolve an NSView that can host the WKWebView from JAWT platformInfo. */
void *cmp_macos_host_view_from_jawt(void *platformInfo, int *host_is_awt_out) {
    if (host_is_awt_out) *host_is_awt_out = 0;
    if (!platformInfo) return NULL;
    id info = (__bridge id)platformInfo;
    NSView *host = nil;
    int host_is_awt = 0;

    if ([info isKindOfClass:[NSView class]]) {
        host = (NSView *)info;
        host_is_awt = 1;
    } else if ([info respondsToSelector:@selector(windowLayer)]) {
        CALayer *windowLayer = [(id<CmpJAWTSurfaceLayers>)info windowLayer];
        for (CALayer *layer = windowLayer; layer; layer = layer.superlayer) {
            id delegate = layer.delegate;
            if (![delegate isKindOfClass:[NSView class]]) continue;
            NSView *candidate = (NSView *)delegate;
            const char *cls = class_getName(object_getClass(candidate));
            if (cls && strstr(cls, "AWT") != NULL) {
                host = candidate;
                host_is_awt = 1;
                break;
            }
            if (!host && candidate.window.contentView) {
                host = candidate.window.contentView;
            }
        }
        if (!host) {
            CALayer *surfaceLayer = nil;
            if ([info respondsToSelector:@selector(layer)]) {
                surfaceLayer = [(id<CmpJAWTSurfaceLayers>)info layer];
            }
            NSView *fromSurface = nil;
            if ([surfaceLayer.delegate isKindOfClass:[NSView class]]) {
                fromSurface = (NSView *)surfaceLayer.delegate;
            }
            if (fromSurface.window.contentView) {
                host = fromSurface.window.contentView;
            }
        }
    }

    if (host_is_awt_out) *host_is_awt_out = host_is_awt;
    return host ? (__bridge void *)host : NULL;
}

void cmp_webview_attach_macos(cmp_webview *view, void *host, int host_is_awt, int x, int y, int w, int h) {
    if (!view || !host) return;
    run_on_main_sync(^{
        WKWebView *webView = wv(view);
        NSView *hostView = (__bridge NSView *)host;
        if (!webView || !hostView) return;
        stop_observing_host_frame(view);
        if (view->hostView) {
            CFBridgingRelease(view->hostView);
            view->hostView = NULL;
        }
        view->hostView = (void *)CFBridgingRetain(hostView);
        view->host_is_awt = host_is_awt;
        view->attached = 1;
        /* dsi->bounds on macOS AWT can be the full AWTView size. Keep the WKWebView hidden
         * until Kotlin's immediate syncBounds call supplies exact rootPane-relative bounds. */
        (void)x;
        (void)y;
        (void)w;
        (void)h;
        view->last_x = 0;
        view->last_y = 0;
        view->last_w = 0;
        view->last_h = 0;
        view->underlay = 0;
        [hostView setWantsLayer:YES];
        [webView removeFromSuperview];
        if (view->containerView) {
            NSView *container = (__bridge NSView *)view->containerView;
            [container removeFromSuperview];
        }
        [hostView addSubview:webView];
        observe_host_frame(view, hostView);
        apply_frame(view);
    });
}

int cmp_webview_attach_macos_underlay(cmp_webview *view, void *host, int host_is_awt) {
    if (!view || !host) return 0;
    __block int ok = 0;
    run_on_main_sync(^{
        WKWebView *webView = wv(view);
        NSView *hostView = (__bridge NSView *)host;
        if (!webView || !hostView) return;
        CALayer *metal = metal_layer_for_host(hostView);
        if (!metal) {
            /* Skiko Metal has not installed AWTMetalLayer yet; caller should retry or fall back. */
            return;
        }
        stop_observing_host_frame(view);
        if (view->hostView) {
            CFBridgingRelease(view->hostView);
            view->hostView = NULL;
        }
        if (view->metalLayer) {
            CFBridgingRelease(view->metalLayer);
            view->metalLayer = NULL;
        }
        view->hostView = (void *)CFBridgingRetain(hostView);
        view->metalLayer = (void *)CFBridgingRetain(metal);
        view->host_is_awt = host_is_awt;
        view->attached = 1;
        view->underlay = 1;
        view->last_x = 0;
        view->last_y = 0;
        view->last_w = 0;
        view->last_h = 0;
        make_metal_layer_transparent(metal);
        [hostView setWantsLayer:YES];
        NSView *container = container_view(view);
        if (!container) {
            container = [[CmpUnderlayContainerView alloc] initWithFrame:NSMakeRect(0, 0, 1, 1)];
            container.wantsLayer = YES;
            container.layer.masksToBounds = YES;
            view->containerView = (void *)CFBridgingRetain(container);
        }
        [webView removeFromSuperview];
        [container removeFromSuperview];
        [hostView addSubview:container positioned:NSWindowBelow relativeTo:nil];
        [container addSubview:webView];
        webView.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
        observe_host_frame(view, hostView);
        apply_frame(view);
        ok = 1;
    });
    return ok;
}

void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid) {
    (void)view;
    (void)parent_xid;
}

void cmp_webview_detach(cmp_webview *view) {
    if (!view) return;
    run_on_main_sync(^{
        WKWebView *webView = wv(view);
        view->attached = 0;
        view->underlay = 0;
        view->webview_focused = 0;
        stop_observing_host_frame(view);
        if (view->keyMonitor) {
            [NSEvent removeMonitor:(__bridge id)view->keyMonitor];
            CFBridgingRelease(view->keyMonitor);
            view->keyMonitor = NULL;
        }
        if (webView) {
            [webView removeFromSuperview];
            webView.hidden = YES;
        }
        if (view->containerView) {
            NSView *container = (__bridge NSView *)view->containerView;
            [container removeFromSuperview];
            container.hidden = YES;
        }
        if (view->metalLayer) {
            CFBridgingRelease(view->metalLayer);
            view->metalLayer = NULL;
        }
        if (view->hostView) {
            CFBridgingRelease(view->hostView);
            view->hostView = NULL;
        }
    });
}

void cmp_webview_resize(cmp_webview *view, int width, int height) {
    if (!view) return;
    run_on_main_async(^{
        view->last_w = width;
        view->last_h = height;
        if (view->attached) apply_frame(view);
    });
}

void cmp_webview_set_bounds(cmp_webview *view, int x, int y, int width, int height) {
    if (!view) return;
    run_on_main_async(^{
        view->last_x = x;
        view->last_y = y;
        view->last_w = width;
        view->last_h = height;
        if (view->attached) apply_frame(view);
    });
}

void *cmp_webview_native_handle(cmp_webview *view) {
    return view ? view->webView : NULL;
}

const char *cmp_webview_engine_name(void) {
    return "WKWebView";
}

static NSEventType ns_event_type_for_pointer(int type) {
    switch (type) {
        case 1: return NSEventTypeLeftMouseDown;
        case 2: return NSEventTypeLeftMouseUp;
        case 3: return NSEventTypeLeftMouseDragged;
        case 7: return NSEventTypeRightMouseDown;
        case 8: return NSEventTypeRightMouseUp;
        default: return NSEventTypeMouseMoved;
    }
}

static void install_key_monitor(cmp_webview *view) {
    if (!view || view->keyMonitor) return;
    cmp_webview *owner = view;
    id monitor = [NSEvent addLocalMonitorForEventsMatchingMask:(NSEventMaskKeyDown | NSEventMaskKeyUp | NSEventMaskFlagsChanged)
                                                      handler:^NSEvent *(NSEvent *event) {
        if (!owner->webview_focused || !owner->attached || !owner->underlay) return event;
        WKWebView *webView = wv(owner);
        NSWindow *window = webView.window;
        if (!webView || !window) return event;
        if (event.window && event.window != window) return event;
        /* WKWebView is first responder, but AWT's key pipeline can still swallow IME.
         * Deliver the event to the current first responder and consume it so AppKit
         * does not also route the same key through AWTView. */
        NSResponder *responder = window.firstResponder ?: webView;
        if (event.type == NSEventTypeKeyDown) {
            [responder keyDown:event];
        } else if (event.type == NSEventTypeKeyUp) {
            [responder keyUp:event];
        } else {
            [responder flagsChanged:event];
        }
        return nil;
    }];
    view->keyMonitor = (void *)CFBridgingRetain(monitor);
}

void cmp_webview_set_webview_focused(cmp_webview *view, int focused) {
    if (!view) return;
    run_on_main_async(^{
        WKWebView *webView = wv(view);
        NSView *host = host_view(view);
        NSWindow *window = webView.window ?: host.window;
        view->webview_focused = focused ? 1 : 0;
        if (!window) return;
        if (focused && webView) {
            if (!window.isKeyWindow) [window makeKeyAndOrderFront:nil];
            [window makeFirstResponder:webView];
            install_key_monitor(view);
        } else if (host) {
            [window makeFirstResponder:host];
            if (view->keyMonitor) {
                [NSEvent removeMonitor:(__bridge id)view->keyMonitor];
                CFBridgingRelease(view->keyMonitor);
                view->keyMonitor = NULL;
            }
        }
    });
}

int cmp_webview_forward_pointer(
    cmp_webview *view,
    int type,
    int x,
    int y,
    int button,
    float dx,
    float dy,
    int modifiers
) {
    (void)button;
    if (!view || !view->underlay || !view->attached) return 0;
    __block int handled = 0;
    run_on_main_sync(^{
        WKWebView *webView = wv(view);
        NSView *host = host_view(view);
        NSView *container = container_view(view);
        NSWindow *window = webView.window ?: host.window;
        if (!webView || !host || !container || !window || container.hidden) return;

        NSPoint hostPoint = host.isFlipped
            ? NSMakePoint((CGFloat)x, (CGFloat)y)
            : NSMakePoint((CGFloat)x, host.bounds.size.height - (CGFloat)y);
        NSPoint windowPoint = [host convertPoint:hostPoint toView:nil];
        NSPoint containerPoint = [container convertPoint:hostPoint fromView:host];
        NSView *webSuperview = webView.superview ?: container;
        NSPoint hitPoint = [webSuperview convertPoint:containerPoint fromView:container];
        NSView *hit = [webView hitTest:hitPoint];
        if (!hit) hit = webView;

        NSEventModifierFlags flags = 0;
        if (modifiers & 1) flags |= NSEventModifierFlagShift;
        if (modifiers & 2) flags |= NSEventModifierFlagControl;
        if (modifiers & 4) flags |= NSEventModifierFlagOption;
        if (modifiers & 8) flags |= NSEventModifierFlagCommand;

        if (type == 4) {
            /* Compose Desktop scrollDelta is in line units, not pixels. */
            int32_t pixelDx = (int32_t)lroundf(-dx * 40.0f);
            int32_t pixelDy = (int32_t)lroundf(-dy * 40.0f);
            CGEventRef cg = CGEventCreateScrollWheelEvent(
                NULL, kCGScrollEventUnitPixel, 2, pixelDy, pixelDx);
            if (!cg) return;
            NSPoint screenPoint = [window convertPointToScreen:windowPoint];
            NSScreen *mainScreen = [[NSScreen screens] firstObject] ?: window.screen;
            CGFloat cgY = mainScreen ? (NSMaxY(mainScreen.frame) - screenPoint.y) : screenPoint.y;
            CGEventSetLocation(cg, CGPointMake(screenPoint.x, cgY));
            NSEvent *scroll = [NSEvent eventWithCGEvent:cg];
            CFRelease(cg);
            if (scroll) {
                [hit scrollWheel:scroll];
                handled = 1;
            }
            return;
        }

        if (type == 5) {
            NSEvent *enter = [NSEvent enterExitEventWithType:NSEventTypeMouseEntered
                                                    location:windowPoint
                                               modifierFlags:flags
                                                   timestamp:NSProcessInfo.processInfo.systemUptime
                                                windowNumber:window.windowNumber
                                                     context:nil
                                                 eventNumber:0
                                              trackingNumber:0
                                                    userData:NULL];
            [hit mouseEntered:enter];
            handled = 1;
            return;
        }
        if (type == 6) {
            NSEvent *exit = [NSEvent enterExitEventWithType:NSEventTypeMouseExited
                                                   location:windowPoint
                                              modifierFlags:flags
                                                  timestamp:NSProcessInfo.processInfo.systemUptime
                                               windowNumber:window.windowNumber
                                                    context:nil
                                                eventNumber:0
                                             trackingNumber:0
                                                   userData:NULL];
            [hit mouseExited:exit];
            handled = 1;
            return;
        }

        NSEventType nsType = ns_event_type_for_pointer(type);
        NSInteger clickCount = 0;
        if (type == 1 || type == 7) {
            int button = (type == 7) ? 1 : 0;
            double now = NSProcessInfo.processInfo.systemUptime;
            double interval = [NSEvent doubleClickInterval];
            int dxClick = x - view->last_click_x;
            int dyClick = y - view->last_click_y;
            int closeEnough = (dxClick * dxClick + dyClick * dyClick) <= 16;
            if (view->last_click_count >= 1 && view->last_click_count < 3 &&
                view->last_click_button == button &&
                (now - view->last_click_time) <= interval &&
                closeEnough) {
                clickCount = view->last_click_count + 1;
            } else {
                clickCount = 1;
            }
            view->last_click_count = (int)clickCount;
            view->last_click_button = button;
            view->last_click_time = now;
            view->last_click_x = x;
            view->last_click_y = y;
        } else if (type == 2 || type == 8) {
            clickCount = view->last_click_count > 0 ? view->last_click_count : 1;
        }
        NSEvent *event = [NSEvent mouseEventWithType:nsType
                                           location:windowPoint
                                      modifierFlags:flags
                                          timestamp:NSProcessInfo.processInfo.systemUptime
                                       windowNumber:window.windowNumber
                                            context:nil
                                        eventNumber:0
                                         clickCount:clickCount
                                           pressure:(type == 2 || type == 8) ? 0.0 : 1.0];
        if (!event) return;
        switch (type) {
            case 1:
                view->webview_focused = 1;
                if (!window.isKeyWindow) [window makeKeyAndOrderFront:nil];
                [window makeFirstResponder:webView];
                install_key_monitor(view);
                [hit mouseDown:event];
                break;
            case 2:
                [hit mouseUp:event];
                break;
            case 3:
                [hit mouseDragged:event];
                break;
            case 7:
                view->webview_focused = 1;
                if (!window.isKeyWindow) [window makeKeyAndOrderFront:nil];
                [window makeFirstResponder:webView];
                install_key_monitor(view);
                [hit rightMouseDown:event];
                break;
            case 8:
                [hit rightMouseUp:event];
                break;
            default:
                [hit mouseMoved:event];
                break;
        }
        handled = 1;
    });
    return handled;
}

int cmp_webview_underlay_available(void *host) {
    if (!host) return 0;
    __block int available = 0;
    run_on_main_sync(^{
        NSView *hostView = (__bridge NSView *)host;
        available = metal_layer_for_host(hostView) ? 1 : 0;
    });
    return available;
}

/* Silence unused helper warning if the compiler is picky about dup_utf8. */
static void cmp_macos_keep_helpers(void) {
    (void)dup_utf8;
}

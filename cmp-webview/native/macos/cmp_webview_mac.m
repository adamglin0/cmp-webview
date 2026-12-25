#import "../include/cmp_webview.h"
#import <Cocoa/Cocoa.h>
#import <WebKit/WebKit.h>
#import <stdlib.h>
#import <string.h>

@interface CmpNavDelegate : NSObject <WKNavigationDelegate, WKScriptMessageHandler>
@property(nonatomic, assign) cmp_webview *owner;
@end

struct cmp_webview {
    WKWebView *webView;
    NSWindow *window;
    CmpNavDelegate *delegate;
    cmp_event_cb cb;
    void *user;
};

@implementation CmpNavDelegate
- (void)emit:(const char *)type payload:(NSString *)payload {
    if (self.owner && self.owner->cb) {
        self.owner->cb(self.owner->user, type, payload ? payload.UTF8String : "");
    }
}
- (void)webView:(WKWebView *)webView didStartProvisionalNavigation:(WKNavigation *)navigation {
    [self emit:"loading" payload:@"1|0.1"];
    [self emit:"url" payload:webView.URL.absoluteString];
}
- (void)webView:(WKWebView *)webView didFinishNavigation:(WKNavigation *)navigation {
    [self emit:"url" payload:webView.URL.absoluteString];
    [self emit:"title" payload:webView.title];
    [self emit:"loading" payload:@"0|1"];
    NSString *history = [NSString stringWithFormat:@"%d|%d", webView.canGoBack ? 1 : 0, webView.canGoForward ? 1 : 0];
    [self emit:"history" payload:history];
}
- (void)webView:(WKWebView *)webView didFailProvisionalNavigation:(WKNavigation *)navigation withError:(NSError *)error {
    NSString *payload = [NSString stringWithFormat:@"%@|%ld|%@", webView.URL.absoluteString ?: @"", (long)error.code, error.localizedDescription];
    [self emit:"error" payload:payload];
}
- (void)userContentController:(WKUserContentController *)userContentController didReceiveScriptMessage:(WKScriptMessage *)message {
    [self emit:"jsmessage" payload:[message.body description]];
}
@end

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    cmp_webview *view = calloc(1, sizeof(cmp_webview));
    view->cb = cb;
    view->user = user;
    WKWebViewConfiguration *config = [[WKWebViewConfiguration alloc] init];
    view->delegate = [[CmpNavDelegate alloc] init];
    view->delegate.owner = view;
    [config.userContentController addScriptMessageHandler:view->delegate name:@"cmpWebView"];
    view->webView = [[WKWebView alloc] initWithFrame:NSMakeRect(0, 0, 800, 600) configuration:config];
    view->webView.navigationDelegate = view->delegate;
    view->window = [[NSWindow alloc] initWithContentRect:NSMakeRect(0, 0, 800, 600)
                                              styleMask:NSWindowStyleMaskBorderless
                                                backing:NSBackingStoreBuffered
                                                  defer:NO];
    view->window.contentView = view->webView;
    return view;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    (void)view;
    (void)cb;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    [view->webView.configuration.userContentController removeScriptMessageHandlerForName:@"cmpWebView"];
    [view->window close];
    free(view);
}

void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers) {
    (void)headers;
    NSURL *nsurl = [NSURL URLWithString:[NSString stringWithUTF8String:url]];
    [view->webView loadRequest:[NSURLRequest requestWithURL:nsurl]];
}

void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url) {
    NSURL *base = base_url ? [NSURL URLWithString:[NSString stringWithUTF8String:base_url]] : nil;
    [view->webView loadHTMLString:[NSString stringWithUTF8String:html] baseURL:base];
}

void cmp_webview_go_back(cmp_webview *view) { [view->webView goBack]; }
void cmp_webview_go_forward(cmp_webview *view) { [view->webView goForward]; }
void cmp_webview_reload(cmp_webview *view) { [view->webView reload]; }
void cmp_webview_stop(cmp_webview *view) { [view->webView stopLoading]; }

void cmp_webview_eval(cmp_webview *view, const char *script, int request_id) {
    [view->webView evaluateJavaScript:[NSString stringWithUTF8String:script]
                    completionHandler:^(id result, NSError *error) {
                        char payload[64];
                        snprintf(payload, sizeof(payload), "%d|", request_id);
                        if (view->cb) view->cb(view->user, "jsresult", payload);
                    }];
}

void cmp_webview_add_js_handler(cmp_webview *view, const char *name) { (void)view; (void)name; }
void cmp_webview_remove_js_handler(cmp_webview *view, const char *name) { (void)view; (void)name; }

void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid) {
    (void)parent_xid;
    [view->window orderFront:nil];
}

void cmp_webview_detach(cmp_webview *view) { [view->window orderOut:nil]; }

void cmp_webview_resize(cmp_webview *view, int width, int height) {
    [view->webView setFrame:NSMakeRect(0, 0, width, height)];
    [view->window setContentSize:NSMakeSize(width, height)];
}

void *cmp_webview_native_handle(cmp_webview *view) { return (__bridge void *)view->webView; }
const char *cmp_webview_engine_name(void) { return "WKWebView"; }

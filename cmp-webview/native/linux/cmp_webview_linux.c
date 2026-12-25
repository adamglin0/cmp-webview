#define _GNU_SOURCE
#include "../include/cmp_webview.h"

#include <gtk/gtk.h>
#include <webkit2/webkit2.h>
#include <gdk/gdkx.h>
#include <X11/Xlib.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct cmp_webview {
    GtkWidget *window;
    GtkWidget *web_view;
    cmp_event_cb cb;
    cmp_nav_cb nav_cb;
    void *user;
    unsigned long parent_xid;
};

static pthread_once_t gtk_once = PTHREAD_ONCE_INIT;
static pthread_t gtk_thread;
static int gtk_ready = 0;

static void emit_event(cmp_webview *view, const char *type, const char *payload) {
    if (view && view->cb) {
        view->cb(view->user, type, payload ? payload : "");
    }
}

static gboolean on_load_changed(WebKitWebView *web_view, WebKitLoadEvent event, gpointer data) {
    cmp_webview *view = (cmp_webview *)data;
    const gchar *uri = webkit_web_view_get_uri(web_view);
    if (event == WEBKIT_LOAD_STARTED) {
        emit_event(view, "loading", "1|0.05");
        emit_event(view, "url", uri);
    } else if (event == WEBKIT_LOAD_COMMITTED) {
        emit_event(view, "url", uri);
        emit_event(view, "loading", "1|0.5");
    } else if (event == WEBKIT_LOAD_FINISHED) {
        emit_event(view, "url", uri);
        emit_event(view, "title", webkit_web_view_get_title(web_view));
        emit_event(view, "loading", "0|1");
        char history[32];
        snprintf(history, sizeof(history), "%d|%d",
                 webkit_web_view_can_go_back(web_view) ? 1 : 0,
                 webkit_web_view_can_go_forward(web_view) ? 1 : 0);
        emit_event(view, "history", history);
    }
    return FALSE;
}

static gboolean on_decide_policy(WebKitWebView *web_view,
                                 WebKitPolicyDecision *decision,
                                 WebKitPolicyDecisionType type,
                                 gpointer data) {
    (void)web_view;
    cmp_webview *view = (cmp_webview *)data;
    if (type != WEBKIT_POLICY_DECISION_TYPE_NAVIGATION_ACTION &&
        type != WEBKIT_POLICY_DECISION_TYPE_NEW_WINDOW_ACTION) {
        return FALSE;
    }
    WebKitNavigationPolicyDecision *nav = WEBKIT_NAVIGATION_POLICY_DECISION(decision);
    WebKitNavigationAction *action = webkit_navigation_policy_decision_get_navigation_action(nav);
    WebKitURIRequest *request = webkit_navigation_action_get_request(action);
    const gchar *uri = webkit_uri_request_get_uri(request);
    int allow = 1;
    if (view->nav_cb) {
        allow = view->nav_cb(view->user, uri ? uri : "");
    }
    if (allow) {
        webkit_policy_decision_use(decision);
    } else {
        webkit_policy_decision_ignore(decision);
    }
    return TRUE;
}

static gboolean on_load_failed(WebKitWebView *web_view, WebKitLoadEvent event, gchar *uri, GError *error, gpointer data) {
    (void)web_view;
    (void)event;
    cmp_webview *view = (cmp_webview *)data;
    char payload[1024];
    snprintf(payload, sizeof(payload), "%s|%d|%s", uri ? uri : "", error ? error->code : 0,
             error && error->message ? error->message : "load failed");
    emit_event(view, "error", payload);
    return FALSE;
}

static void on_named_script_message(WebKitUserContentManager *manager, WebKitJavascriptResult *result, gpointer data) {
    cmp_webview *view = (cmp_webview *)data;
    JSCValue *value = webkit_javascript_result_get_js_value(result);
    char *text = jsc_value_to_string(value);
    (void)manager;
    if (text) {
        emit_event(view, "jsmessage", text);
        g_free(text);
    }
}

static void *gtk_thread_main(void *arg) {
    (void)arg;
    gtk_init(0, NULL);
    gtk_ready = 1;
    gtk_main();
    return NULL;
}

static void start_gtk(void) {
    XInitThreads();
    pthread_create(&gtk_thread, NULL, gtk_thread_main, NULL);
    while (!gtk_ready) {
        g_usleep(1000);
    }
}

static void ensure_gtk(void) {
    pthread_once(&gtk_once, start_gtk);
}

typedef struct {
    cmp_webview *view;
    char *a;
    char *b;
    int request_id;
    int width;
    int height;
    unsigned long xid;
} IdleCall;

static gboolean idle_load_url(gpointer data) {
    IdleCall *call = data;
    webkit_web_view_load_uri(WEBKIT_WEB_VIEW(call->view->web_view), call->a);
    free(call->a);
    free(call);
    return FALSE;
}

static gboolean idle_load_html(gpointer data) {
    IdleCall *call = data;
    webkit_web_view_load_html(WEBKIT_WEB_VIEW(call->view->web_view), call->a, call->b);
    free(call->a);
    free(call->b);
    free(call);
    return FALSE;
}

static void on_eval_finished(GObject *object, GAsyncResult *res, gpointer data) {
    IdleCall *call = data;
    GError *error = NULL;
    WebKitJavascriptResult *js_result =
        webkit_web_view_run_javascript_finish(WEBKIT_WEB_VIEW(object), res, &error);
    char prefix[64];
    if (error) {
        snprintf(prefix, sizeof(prefix), "%d|E|", call->request_id);
        size_t len = strlen(prefix) + strlen(error->message ? error->message : "eval failed") + 1;
        char *payload = malloc(len);
        snprintf(payload, len, "%s%s", prefix, error->message ? error->message : "eval failed");
        emit_event(call->view, "jsresult", payload);
        free(payload);
        g_error_free(error);
    } else {
        const char *text = "null";
        char *owned = NULL;
        if (js_result) {
            JSCValue *value = webkit_javascript_result_get_js_value(js_result);
            if (value && !jsc_value_is_null(value) && !jsc_value_is_undefined(value)) {
                owned = jsc_value_to_string(value);
                text = owned ? owned : "null";
            }
            webkit_javascript_result_unref(js_result);
        }
        snprintf(prefix, sizeof(prefix), "%d|S|", call->request_id);
        size_t len = strlen(prefix) + strlen(text) + 1;
        char *payload = malloc(len);
        snprintf(payload, len, "%s%s", prefix, text);
        emit_event(call->view, "jsresult", payload);
        free(payload);
        g_free(owned);
    }
    free(call->a);
    free(call);
}

static gboolean idle_eval(gpointer data) {
    IdleCall *call = data;
    webkit_web_view_run_javascript(WEBKIT_WEB_VIEW(call->view->web_view), call->a, NULL, on_eval_finished, call);
    return FALSE;
}

static gboolean idle_simple(gpointer data) {
    IdleCall *call = data;
    WebKitWebView *wv = WEBKIT_WEB_VIEW(call->view->web_view);
    if (call->request_id == 1) webkit_web_view_go_back(wv);
    else if (call->request_id == 2) webkit_web_view_go_forward(wv);
    else if (call->request_id == 3) webkit_web_view_reload(wv);
    else if (call->request_id == 4) webkit_web_view_stop_loading(wv);
    free(call);
    return FALSE;
}

static gboolean idle_resize(gpointer data) {
    IdleCall *call = data;
    gtk_widget_set_size_request(call->view->web_view, call->width, call->height);
    gtk_window_resize(GTK_WINDOW(call->view->window), call->width, call->height);
    free(call);
    return FALSE;
}

static gboolean idle_attach(gpointer data) {
    IdleCall *call = data;
    cmp_webview *view = call->view;
    view->parent_xid = call->xid;
    gtk_widget_show_all(view->window);
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    if (gdk_window && call->xid) {
        Display *display = gdk_x11_display_get_xdisplay(gdk_window_get_display(gdk_window));
        Window child = gdk_x11_window_get_xid(gdk_window);
        XReparentWindow(display, child, (Window)call->xid, 0, 0);
        XMapWindow(display, child);
        XFlush(display);
    }
    free(call);
    return FALSE;
}

static gboolean idle_detach(gpointer data) {
    IdleCall *call = data;
    gtk_widget_hide(call->view->window);
    free(call);
    return FALSE;
}

static gboolean idle_add_handler(gpointer data) {
    IdleCall *call = data;
    WebKitUserContentManager *manager =
        webkit_web_view_get_user_content_manager(WEBKIT_WEB_VIEW(call->view->web_view));
    char signal[256];
    snprintf(signal, sizeof(signal), "script-message-received::%s", call->a);
    g_signal_connect(manager, signal, G_CALLBACK(on_named_script_message), call->view);
    webkit_user_content_manager_register_script_message_handler(manager, call->a);
    char script[1024];
    snprintf(script, sizeof(script),
             "(function(){var n='%s';if(!window[n])window[n]={};"
             "window[n].postMessage=function(m){var p=(typeof m==='string')?m:JSON.stringify(m);"
             "window.webkit.messageHandlers[n].postMessage(n+'|'+p);};})();",
             call->a);
    webkit_web_view_run_javascript(WEBKIT_WEB_VIEW(call->view->web_view), script, NULL, NULL, NULL);
    free(call->a);
    free(call);
    return FALSE;
}

static gboolean idle_remove_handler(gpointer data) {
    IdleCall *call = data;
    WebKitUserContentManager *manager =
        webkit_web_view_get_user_content_manager(WEBKIT_WEB_VIEW(call->view->web_view));
    webkit_user_content_manager_unregister_script_message_handler(manager, call->a);
    free(call->a);
    free(call);
    return FALSE;
}

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    ensure_gtk();
    cmp_webview *view = calloc(1, sizeof(cmp_webview));
    view->cb = cb;
    view->user = user;
    view->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_decorated(GTK_WINDOW(view->window), FALSE);
    view->web_view = webkit_web_view_new();
    gtk_container_add(GTK_CONTAINER(view->window), view->web_view);
    g_signal_connect(view->web_view, "load-changed", G_CALLBACK(on_load_changed), view);
    g_signal_connect(view->web_view, "load-failed", G_CALLBACK(on_load_failed), view);
    g_signal_connect(view->web_view, "decide-policy", G_CALLBACK(on_decide_policy), view);
    gtk_widget_realize(view->window);
    return view;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    if (view) view->nav_cb = cb;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    gtk_widget_destroy(view->window);
    free(view);
}

void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers) {
    (void)headers;
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->a = strdup(url ? url : "about:blank");
    g_idle_add(idle_load_url, call);
}

void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->a = strdup(html ? html : "");
    call->b = base_url ? strdup(base_url) : NULL;
    g_idle_add(idle_load_html, call);
}

void cmp_webview_go_back(cmp_webview *view) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->request_id = 1;
    g_idle_add(idle_simple, call);
}

void cmp_webview_go_forward(cmp_webview *view) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->request_id = 2;
    g_idle_add(idle_simple, call);
}

void cmp_webview_reload(cmp_webview *view) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->request_id = 3;
    g_idle_add(idle_simple, call);
}

void cmp_webview_stop(cmp_webview *view) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->request_id = 4;
    g_idle_add(idle_simple, call);
}

void cmp_webview_eval(cmp_webview *view, const char *script, int request_id) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->a = strdup(script ? script : "");
    call->request_id = request_id;
    g_idle_add(idle_eval, call);
}

void cmp_webview_add_js_handler(cmp_webview *view, const char *name) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->a = strdup(name ? name : "");
    g_idle_add(idle_add_handler, call);
}

void cmp_webview_remove_js_handler(cmp_webview *view, const char *name) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->a = strdup(name ? name : "");
    g_idle_add(idle_remove_handler, call);
}

void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->xid = parent_xid;
    g_idle_add(idle_attach, call);
}

void cmp_webview_detach(cmp_webview *view) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    g_idle_add(idle_detach, call);
}

void cmp_webview_resize(cmp_webview *view, int width, int height) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->width = width;
    call->height = height;
    g_idle_add(idle_resize, call);
}

void *cmp_webview_native_handle(cmp_webview *view) {
    return view ? view->web_view : NULL;
}

const char *cmp_webview_engine_name(void) {
    return "WebKitGTK";
}

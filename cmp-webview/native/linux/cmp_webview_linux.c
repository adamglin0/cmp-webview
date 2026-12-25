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
    int attached;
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

/*
 * GTK is not thread-safe: every GTK/WebKit call must run on the thread that owns the
 * GTK main loop. JNI entry points arrive on JVM threads (AWT EDT, Compose threads), so
 * widget creation and destruction are dispatched to the GTK thread and waited for.
 * Other operations are dispatched asynchronously with g_idle_add.
 */
typedef struct {
    void (*fn)(void *);
    void *data;
    int done;
    pthread_mutex_t mutex;
    pthread_cond_t cond;
} SyncCall;

static gboolean run_sync_call(gpointer data) {
    SyncCall *call = (SyncCall *)data;
    call->fn(call->data);
    pthread_mutex_lock(&call->mutex);
    call->done = 1;
    pthread_cond_signal(&call->cond);
    pthread_mutex_unlock(&call->mutex);
    return FALSE;
}

static int on_gtk_thread(void) {
    return pthread_equal(pthread_self(), gtk_thread);
}

static void run_on_gtk_thread_sync(void (*fn)(void *), void *data) {
    if (on_gtk_thread()) {
        fn(data);
        return;
    }
    SyncCall call;
    call.fn = fn;
    call.data = data;
    call.done = 0;
    pthread_mutex_init(&call.mutex, NULL);
    pthread_cond_init(&call.cond, NULL);
    g_idle_add(run_sync_call, &call);
    pthread_mutex_lock(&call.mutex);
    while (!call.done) {
        pthread_cond_wait(&call.cond, &call.mutex);
    }
    pthread_mutex_unlock(&call.mutex);
    pthread_mutex_destroy(&call.mutex);
    pthread_cond_destroy(&call.cond);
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
    cmp_webview *view = call->view;
    if (call->width > 0 && call->height > 0) {
        gtk_window_resize(GTK_WINDOW(view->window), call->width, call->height);
        GdkWindow *gdk_window = gtk_widget_get_window(view->window);
        if (gdk_window) {
            gdk_window_move_resize(gdk_window, 0, 0, call->width, call->height);
        }
    }
    free(call);
    return FALSE;
}

static Display *view_xdisplay(cmp_webview *view) {
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    if (!gdk_window) return NULL;
    GdkDisplay *gdk_display = gdk_window_get_display(gdk_window);
    if (!GDK_IS_X11_DISPLAY(gdk_display)) return NULL;
    return gdk_x11_display_get_xdisplay(gdk_display);
}

/* Resize the embedded X11 window so it exactly fills its AWT parent. */
static void fit_to_parent(cmp_webview *view) {
    if (!view->parent_xid) return;
    Display *display = view_xdisplay(view);
    if (!display) return;
    XWindowAttributes attrs;
    if (!XGetWindowAttributes(display, (Window)view->parent_xid, &attrs)) return;
    if (attrs.width <= 0 || attrs.height <= 0) return;
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    gtk_widget_set_size_request(view->window, attrs.width, attrs.height);
    gtk_window_resize(GTK_WINDOW(view->window), attrs.width, attrs.height);
    if (gdk_window) {
        gdk_window_move_resize(gdk_window, 0, 0, attrs.width, attrs.height);
    }
    XMoveResizeWindow(display, gdk_x11_window_get_xid(gdk_window), 0, 0,
                      (unsigned int)attrs.width, (unsigned int)attrs.height);
}

static gboolean idle_attach(gpointer data) {
    IdleCall *call = data;
    cmp_webview *view = call->view;
    view->parent_xid = call->xid;
    view->attached = 1;

    /*
     * The GTK window is a temporary toplevel until it is reparented into the AWT canvas.
     * Mark it override-redirect *before* it is mapped so the window manager never frames
     * it (a WM frame would become the parent and defeat XReparentWindow into the canvas).
     */
    gtk_widget_realize(view->window);
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    if (gdk_window) {
        gdk_window_set_override_redirect(gdk_window, TRUE);
    }
    fit_to_parent(view);
    gtk_widget_show_all(view->window);
    gdk_window = gtk_widget_get_window(view->window);
    if (gdk_window && call->xid) {
        Display *display = view_xdisplay(view);
        if (display) {
            Window child = gdk_x11_window_get_xid(gdk_window);
            XReparentWindow(display, child, (Window)call->xid, 0, 0);
            fit_to_parent(view);
            XMapRaised(display, child);
            XFlush(display);
        }
    }
    free(call);
    return FALSE;
}

static gboolean idle_detach(gpointer data) {
    IdleCall *call = data;
    cmp_webview *view = call->view;
    view->attached = 0;
    gtk_widget_hide(view->window);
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

typedef struct {
    cmp_event_cb cb;
    void *user;
    cmp_webview *result;
} CreateArgs;

static void create_on_gtk_thread(void *data) {
    CreateArgs *args = (CreateArgs *)data;
    cmp_webview *view = calloc(1, sizeof(cmp_webview));
    view->cb = args->cb;
    view->user = args->user;
    view->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_decorated(GTK_WINDOW(view->window), FALSE);
    gtk_window_set_type_hint(GTK_WINDOW(view->window), GDK_WINDOW_TYPE_HINT_UTILITY);
    view->web_view = webkit_web_view_new();
    gtk_container_add(GTK_CONTAINER(view->window), view->web_view);
    g_signal_connect(view->web_view, "load-changed", G_CALLBACK(on_load_changed), view);
    g_signal_connect(view->web_view, "load-failed", G_CALLBACK(on_load_failed), view);
    g_signal_connect(view->web_view, "decide-policy", G_CALLBACK(on_decide_policy), view);
    gtk_widget_realize(view->window);
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    if (gdk_window) {
        /* Keep the window manager from managing this window once it is mapped. */
        gdk_window_set_override_redirect(gdk_window, TRUE);
    }
    args->result = view;
}

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    ensure_gtk();
    CreateArgs args = { cb, user, NULL };
    run_on_gtk_thread_sync(create_on_gtk_thread, &args);
    return args.result;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    if (view) view->nav_cb = cb;
}

static gboolean idle_destroy(gpointer data) {
    cmp_webview *view = (cmp_webview *)data;
    gtk_widget_destroy(view->window);
    free(view);
    return FALSE;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    /* Destroy asynchronously on the GTK thread; the caller never touches view again. */
    g_idle_add(idle_destroy, view);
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

/*
 * Detach synchronously. The native window is a child of the AWT canvas; if the canvas is
 * destroyed (for example when its SwingPanel leaves composition during a tab switch) X11
 * destroys all of its children, including this WebView. Reparenting it back to the root and
 * hiding it before returning guarantees it survives the canvas destruction and can be
 * re-attached to the next surface.
 */
static void detach_on_gtk_thread(void *data) {
    cmp_webview *view = (cmp_webview *)data;
    view->attached = 0;
    GdkWindow *gdk_window = gtk_widget_get_window(view->window);
    Display *display = view_xdisplay(view);
    if (gdk_window && display) {
        Window child = gdk_x11_window_get_xid(gdk_window);
        XUnmapWindow(display, child);
        XReparentWindow(display, child, DefaultRootWindow(display), 0, 0);
        XSync(display, False);
    }
    view->parent_xid = 0;
    gtk_widget_hide(view->window);
}

void cmp_webview_detach(cmp_webview *view) {
    if (!view) return;
    run_on_gtk_thread_sync(detach_on_gtk_thread, view);
}

void cmp_webview_resize(cmp_webview *view, int width, int height) {
    IdleCall *call = calloc(1, sizeof(IdleCall));
    call->view = view;
    call->width = width;
    call->height = height;
    g_idle_add(idle_resize, call);
}

void cmp_webview_set_bounds(cmp_webview *view, int x, int y, int width, int height) {
    (void)x;
    (void)y;
    /* Linux X11 Canvas has its own child native window positioned by AWT. */
    cmp_webview_resize(view, width, height);
}

void *cmp_webview_native_handle(cmp_webview *view) {
    return view ? view->web_view : NULL;
}

const char *cmp_webview_engine_name(void) {
    return "WebKitGTK";
}

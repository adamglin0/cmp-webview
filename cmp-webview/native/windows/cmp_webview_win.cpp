#include "../include/cmp_webview.h"

#include <windows.h>
#include <wrl.h>
#include <WebView2.h>

#include <string>
#include <vector>
#include <mutex>
#include <condition_variable>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

using Microsoft::WRL::Callback;
using Microsoft::WRL::ComPtr;

struct PendingOp {
    enum Kind { LoadUrl, LoadHtml, GoBack, GoForward, Reload, Stop, Eval, AddHandler, RemoveHandler } kind;
    std::string a;
    std::string b;
    int request_id;
};

struct cmp_webview {
    HWND parent;
    HWND host;
    cmp_event_cb cb;
    cmp_nav_cb nav_cb;
    void *user;
    ComPtr<ICoreWebView2Controller> controller;
    ComPtr<ICoreWebView2> webview;
    EventRegistrationToken nav_starting_token{};
    EventRegistrationToken nav_completed_token{};
    EventRegistrationToken source_changed_token{};
    EventRegistrationToken title_token{};
    EventRegistrationToken message_token{};
    EventRegistrationToken history_token{};
    int ready;
    int attached;
    int width;
    int height;
    std::vector<std::string> js_handlers;
    std::vector<PendingOp> pending;
};

static const UINT WM_CMP_TASK = WM_APP + 41;
static const wchar_t *kHostClass = L"CmpWebViewHost";
static const wchar_t *kDispatchClass = L"CmpWebViewDispatch";

static HWND g_dispatch = NULL;
static DWORD g_ui_thread = 0;
static HANDLE g_ui_ready = NULL;
static std::once_flag g_ui_once;

static std::wstring utf8_to_wide(const char *text) {
    if (!text || !text[0]) return std::wstring();
    int n = MultiByteToWideChar(CP_UTF8, 0, text, -1, NULL, 0);
    if (n <= 0) return std::wstring();
    std::wstring out((size_t)n - 1, L'\0');
    MultiByteToWideChar(CP_UTF8, 0, text, -1, &out[0], n);
    return out;
}

static std::string wide_to_utf8(const wchar_t *text) {
    if (!text || !text[0]) return std::string();
    int n = WideCharToMultiByte(CP_UTF8, 0, text, -1, NULL, 0, NULL, NULL);
    if (n <= 0) return std::string();
    std::string out((size_t)n - 1, '\0');
    WideCharToMultiByte(CP_UTF8, 0, text, -1, &out[0], n, NULL, NULL);
    return out;
}

static void emit_event(cmp_webview *view, const char *type, const char *payload) {
    if (view && view->cb) {
        view->cb(view->user, type, payload ? payload : "");
    }
}

static void emit_history(cmp_webview *view) {
    if (!view || !view->webview) return;
    BOOL back = FALSE, fwd = FALSE;
    view->webview->get_CanGoBack(&back);
    view->webview->get_CanGoForward(&fwd);
    char payload[32];
    snprintf(payload, sizeof(payload), "%d|%d", back ? 1 : 0, fwd ? 1 : 0);
    emit_event(view, "history", payload);
}

static std::string json_escape_name(const char *name) {
    std::string out;
    for (const char *p = name ? name : ""; *p; p++) {
        if (*p == '\\' || *p == '\'') out.push_back('\\');
        out.push_back(*p);
    }
    return out;
}

static std::wstring handler_script(const char *name) {
    std::string escaped = json_escape_name(name);
    std::string script =
        "(function(){var n='" + escaped + "';if(!window[n])window[n]={};"
        "window[n].postMessage=function(m){var p=(typeof m==='string')?m:JSON.stringify(m);"
        "if(window.chrome&&window.chrome.webview){"
        "window.chrome.webview.postMessage(JSON.stringify({name:n,payload:p}));}};})();";
    return utf8_to_wide(script.c_str());
}

static void resize_controller(cmp_webview *view) {
    if (!view || !view->controller || !view->host) return;
    RECT bounds{};
    GetClientRect(view->host, &bounds);
    if (bounds.right <= bounds.left) bounds.right = bounds.left + (view->width > 0 ? view->width : 1);
    if (bounds.bottom <= bounds.top) bounds.bottom = bounds.top + (view->height > 0 ? view->height : 1);
    view->controller->put_Bounds(bounds);
}

static void apply_handlers(cmp_webview *view) {
    if (!view || !view->webview) return;
    for (const auto &name : view->js_handlers) {
        std::wstring script = handler_script(name.c_str());
        view->webview->AddScriptToExecuteOnDocumentCreated(script.c_str(), nullptr);
        view->webview->ExecuteScript(script.c_str(), nullptr);
    }
}

static void run_op(cmp_webview *view, const PendingOp &op) {
    if (!view || !view->webview) return;
    switch (op.kind) {
    case PendingOp::LoadUrl: {
        std::wstring url = utf8_to_wide(op.a.c_str());
        if (!op.b.empty()) {
            ComPtr<ICoreWebView2_2> webview2;
            ComPtr<ICoreWebView2Environment> env;
            if (SUCCEEDED(view->webview.As(&webview2)) && SUCCEEDED(webview2->get_Environment(&env))) {
                ComPtr<ICoreWebView2WebResourceRequest> request;
                ComPtr<ICoreWebView2Environment2> env2;
                if (SUCCEEDED(env.As(&env2)) &&
                    SUCCEEDED(env2->CreateWebResourceRequest(url.c_str(), L"GET", nullptr, L"", &request))) {
                    ComPtr<ICoreWebView2HttpRequestHeaders> headers;
                    if (SUCCEEDED(request->get_Headers(&headers))) {
                        size_t start = 0;
                        while (start < op.b.size()) {
                            size_t end = op.b.find('\n', start);
                            if (end == std::string::npos) end = op.b.size();
                            std::string line = op.b.substr(start, end - start);
                            size_t sep = line.find(':');
                            if (sep != std::string::npos) {
                                std::string key = line.substr(0, sep);
                                std::string value = line.substr(sep + 1);
                                while (!value.empty() && (value[0] == ' ' || value[0] == '\t')) value.erase(value.begin());
                                headers->SetHeader(utf8_to_wide(key.c_str()).c_str(), utf8_to_wide(value.c_str()).c_str());
                            }
                            start = end + 1;
                        }
                    }
                    webview2->NavigateWithWebResourceRequest(request.Get());
                    break;
                }
            }
        }
        view->webview->Navigate(url.c_str());
        break;
    }
    case PendingOp::LoadHtml: {
        std::wstring html = utf8_to_wide(op.a.c_str());
        view->webview->NavigateToString(html.c_str());
        (void)op.b;
        break;
    }
    case PendingOp::GoBack:
        view->webview->GoBack();
        break;
    case PendingOp::GoForward:
        view->webview->GoForward();
        break;
    case PendingOp::Reload:
        view->webview->Reload();
        break;
    case PendingOp::Stop:
        view->webview->Stop();
        break;
    case PendingOp::Eval: {
        int request_id = op.request_id;
        std::wstring script = utf8_to_wide(op.a.c_str());
        view->webview->ExecuteScript(
            script.c_str(),
            Callback<ICoreWebView2ExecuteScriptCompletedHandler>(
                [view, request_id](HRESULT error, LPCWSTR result) -> HRESULT {
                    char prefix[64];
                    if (FAILED(error)) {
                        snprintf(prefix, sizeof(prefix), "%d|E|", request_id);
                        std::string payload = std::string(prefix) + "eval failed";
                        emit_event(view, "jsresult", payload.c_str());
                    } else {
                        std::string text = wide_to_utf8(result ? result : L"null");
                        if (text.size() >= 2 && text.front() == '"' && text.back() == '"') {
                            text = text.substr(1, text.size() - 2);
                        }
                        snprintf(prefix, sizeof(prefix), "%d|S|", request_id);
                        std::string payload = std::string(prefix) + text;
                        emit_event(view, "jsresult", payload.c_str());
                    }
                    return S_OK;
                })
                .Get());
        break;
    }
    case PendingOp::AddHandler: {
        bool known = false;
        for (const auto &existing : view->js_handlers) {
            if (existing == op.a) known = true;
        }
        if (!known) view->js_handlers.push_back(op.a);
        std::wstring script = handler_script(op.a.c_str());
        view->webview->AddScriptToExecuteOnDocumentCreated(script.c_str(), nullptr);
        view->webview->ExecuteScript(script.c_str(), nullptr);
        break;
    }
    case PendingOp::RemoveHandler: {
        for (auto it = view->js_handlers.begin(); it != view->js_handlers.end();) {
            if (*it == op.a) it = view->js_handlers.erase(it);
            else ++it;
        }
        break;
    }
    }
}

static void flush_pending(cmp_webview *view) {
    if (!view || !view->ready) return;
    std::vector<PendingOp> ops;
    ops.swap(view->pending);
    for (const auto &op : ops) run_op(view, op);
}

static void queue_or_run(cmp_webview *view, PendingOp op) {
    if (!view) return;
    if (view->ready && view->webview) run_op(view, op);
    else view->pending.push_back(std::move(op));
}

static void bind_webview(cmp_webview *view) {
    if (!view || !view->webview) return;
    ComPtr<ICoreWebView2Settings> settings;
    if (SUCCEEDED(view->webview->get_Settings(&settings)) && settings) {
        settings->put_IsScriptEnabled(TRUE);
        settings->put_IsWebMessageEnabled(TRUE);
        settings->put_AreDefaultContextMenusEnabled(TRUE);
    }

    view->webview->add_NavigationStarting(
        Callback<ICoreWebView2NavigationStartingEventHandler>(
            [view](ICoreWebView2 *sender, ICoreWebView2NavigationStartingEventArgs *args) -> HRESULT {
                (void)sender;
                LPWSTR uri = nullptr;
                args->get_Uri(&uri);
                std::string url = wide_to_utf8(uri);
                if (uri) CoTaskMemFree(uri);
                emit_event(view, "loading", "1|0.1");
                emit_event(view, "url", url.c_str());
                int allow = 1;
                if (view->nav_cb) allow = view->nav_cb(view->user, url.c_str());
                if (!allow) args->put_Cancel(TRUE);
                return S_OK;
            })
            .Get(),
        &view->nav_starting_token);

    view->webview->add_NavigationCompleted(
        Callback<ICoreWebView2NavigationCompletedEventHandler>(
            [view](ICoreWebView2 *sender, ICoreWebView2NavigationCompletedEventArgs *args) -> HRESULT {
                BOOL success = FALSE;
                args->get_IsSuccess(&success);
                LPWSTR uri = nullptr;
                sender->get_Source(&uri);
                std::string url = wide_to_utf8(uri);
                if (uri) CoTaskMemFree(uri);
                emit_event(view, "url", url.c_str());
                LPWSTR title = nullptr;
                sender->get_DocumentTitle(&title);
                std::string title_utf8 = wide_to_utf8(title);
                if (title) CoTaskMemFree(title);
                emit_event(view, "title", title_utf8.c_str());
                emit_event(view, "loading", "0|1");
                emit_history(view);
                if (!success) {
                    COREWEBVIEW2_WEB_ERROR_STATUS status = COREWEBVIEW2_WEB_ERROR_STATUS_UNKNOWN;
                    args->get_WebErrorStatus(&status);
                    char payload[1024];
                    snprintf(payload, sizeof(payload), "%s|%d|navigation failed", url.c_str(), (int)status);
                    emit_event(view, "error", payload);
                } else {
                    apply_handlers(view);
                }
                return S_OK;
            })
            .Get(),
        &view->nav_completed_token);

    view->webview->add_SourceChanged(
        Callback<ICoreWebView2SourceChangedEventHandler>(
            [view](ICoreWebView2 *sender, ICoreWebView2SourceChangedEventArgs *args) -> HRESULT {
                (void)args;
                LPWSTR uri = nullptr;
                sender->get_Source(&uri);
                std::string url = wide_to_utf8(uri);
                if (uri) CoTaskMemFree(uri);
                emit_event(view, "url", url.c_str());
                emit_history(view);
                return S_OK;
            })
            .Get(),
        &view->source_changed_token);

    view->webview->add_DocumentTitleChanged(
        Callback<ICoreWebView2DocumentTitleChangedEventHandler>(
            [view](ICoreWebView2 *sender, IUnknown *args) -> HRESULT {
                (void)args;
                LPWSTR title = nullptr;
                sender->get_DocumentTitle(&title);
                std::string title_utf8 = wide_to_utf8(title);
                if (title) CoTaskMemFree(title);
                emit_event(view, "title", title_utf8.c_str());
                return S_OK;
            })
            .Get(),
        &view->title_token);

    view->webview->add_HistoryChanged(
        Callback<ICoreWebView2HistoryChangedEventHandler>(
            [view](ICoreWebView2 *sender, IUnknown *args) -> HRESULT {
                (void)sender;
                (void)args;
                emit_history(view);
                return S_OK;
            })
            .Get(),
        &view->history_token);

    view->webview->add_WebMessageReceived(
        Callback<ICoreWebView2WebMessageReceivedEventHandler>(
            [view](ICoreWebView2 *sender, ICoreWebView2WebMessageReceivedEventArgs *args) -> HRESULT {
                (void)sender;
                LPWSTR raw = nullptr;
                std::string message;
                if (SUCCEEDED(args->TryGetWebMessageAsString(&raw)) && raw) {
                    message = wide_to_utf8(raw);
                    CoTaskMemFree(raw);
                } else {
                    LPWSTR json = nullptr;
                    if (SUCCEEDED(args->get_WebMessageAsJson(&json)) && json) {
                        message = wide_to_utf8(json);
                        CoTaskMemFree(json);
                    }
                }
                std::string name = "cmpWebView";
                std::string payload = message;
                size_t name_key = message.find("\"name\"");
                size_t payload_key = message.find("\"payload\"");
                if (name_key != std::string::npos && payload_key != std::string::npos) {
                    auto extract = [&](size_t key) -> std::string {
                        size_t colon = message.find(':', key);
                        if (colon == std::string::npos) return {};
                        size_t q1 = message.find('"', colon + 1);
                        if (q1 == std::string::npos) return {};
                        size_t q2 = q1 + 1;
                        while (q2 < message.size()) {
                            if (message[q2] == '"' && message[q2 - 1] != '\\') break;
                            q2++;
                        }
                        return message.substr(q1 + 1, q2 - q1 - 1);
                    };
                    std::string parsed_name = extract(name_key);
                    std::string parsed_payload = extract(payload_key);
                    if (!parsed_name.empty()) name = parsed_name;
                    payload = parsed_payload;
                }
                std::string event = name + "|" + payload;
                emit_event(view, "jsmessage", event.c_str());
                return S_OK;
            })
            .Get(),
        &view->message_token);

    view->ready = 1;
    apply_handlers(view);
    resize_controller(view);
    flush_pending(view);
}

static void start_webview(cmp_webview *view) {
    if (!view || !view->host || view->controller) return;
    HRESULT hr = CreateCoreWebView2EnvironmentWithOptions(
        nullptr, nullptr, nullptr,
        Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            [view](HRESULT result, ICoreWebView2Environment *env) -> HRESULT {
                if (FAILED(result) || !env) {
                    emit_event(view, "error", "|1|WebView2 environment creation failed");
                    return S_OK;
                }
                env->CreateCoreWebView2Controller(
                    view->host,
                    Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                        [view](HRESULT result, ICoreWebView2Controller *controller) -> HRESULT {
                            if (FAILED(result) || !controller) {
                                emit_event(view, "error", "|2|WebView2 controller creation failed");
                                return S_OK;
                            }
                            view->controller = controller;
                            controller->get_CoreWebView2(&view->webview);
                            controller->put_IsVisible(view->attached ? TRUE : FALSE);
                            bind_webview(view);
                            return S_OK;
                        })
                        .Get());
                return S_OK;
            })
            .Get());
    if (FAILED(hr)) {
        emit_event(view, "error", "|3|CreateCoreWebView2EnvironmentWithOptions failed");
    }
}

static LRESULT CALLBACK HostProc(HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam) {
    cmp_webview *view = (cmp_webview *)GetWindowLongPtrW(hwnd, GWLP_USERDATA);
    if (msg == WM_SIZE && view) {
        resize_controller(view);
    }
    return DefWindowProcW(hwnd, msg, wparam, lparam);
}

typedef void (*UiTaskFn)(void *);
struct UiTask {
    UiTaskFn fn;
    void *data;
    HANDLE done;
};

static LRESULT CALLBACK DispatchProc(HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam) {
    if (msg == WM_CMP_TASK) {
        UiTask *task = (UiTask *)lparam;
        if (task && task->fn) task->fn(task->data);
        if (task && task->done) SetEvent(task->done);
        else delete task;
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wparam, lparam);
}

static DWORD WINAPI ui_thread_main(LPVOID) {
    CoInitializeEx(NULL, COINIT_APARTMENTTHREADED);
    WNDCLASSW host{};
    host.lpfnWndProc = HostProc;
    host.hInstance = GetModuleHandleW(NULL);
    host.lpszClassName = kHostClass;
    host.hCursor = LoadCursor(NULL, IDC_ARROW);
    RegisterClassW(&host);

    WNDCLASSW dispatch{};
    dispatch.lpfnWndProc = DispatchProc;
    dispatch.hInstance = GetModuleHandleW(NULL);
    dispatch.lpszClassName = kDispatchClass;
    RegisterClassW(&dispatch);

    g_dispatch = CreateWindowExW(0, kDispatchClass, L"", 0, 0, 0, 0, 0, HWND_MESSAGE, NULL,
                                 GetModuleHandleW(NULL), NULL);
    g_ui_thread = GetCurrentThreadId();
    SetEvent(g_ui_ready);

    MSG msg;
    while (GetMessageW(&msg, NULL, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }
    CoUninitialize();
    return 0;
}

static void ensure_ui_thread(void) {
    std::call_once(g_ui_once, [] {
        g_ui_ready = CreateEventW(NULL, TRUE, FALSE, NULL);
        HANDLE thread = CreateThread(NULL, 0, ui_thread_main, NULL, 0, NULL);
        if (thread) CloseHandle(thread);
        WaitForSingleObject(g_ui_ready, INFINITE);
    });
}

static void run_on_ui_sync(UiTaskFn fn, void *data) {
    ensure_ui_thread();
    if (GetCurrentThreadId() == g_ui_thread) {
        fn(data);
        return;
    }
    UiTask task{fn, data, CreateEventW(NULL, TRUE, FALSE, NULL)};
    SendMessageW(g_dispatch, WM_CMP_TASK, 0, (LPARAM)&task);
    WaitForSingleObject(task.done, INFINITE);
    CloseHandle(task.done);
}

static void run_on_ui_async(UiTaskFn fn, void *data) {
    ensure_ui_thread();
    if (GetCurrentThreadId() == g_ui_thread) {
        fn(data);
        return;
    }
    UiTask *task = new UiTask{fn, data, NULL};
    PostMessageW(g_dispatch, WM_CMP_TASK, 0, (LPARAM)task);
}

struct CreateArgs {
    cmp_event_cb cb;
    void *user;
    cmp_webview *result;
};

static void create_on_ui(void *data) {
    CreateArgs *args = (CreateArgs *)data;
    cmp_webview *view = new cmp_webview();
    view->parent = NULL;
    view->host = NULL;
    view->cb = args->cb;
    view->nav_cb = NULL;
    view->user = args->user;
    view->ready = 0;
    view->attached = 0;
    view->width = 800;
    view->height = 600;
    view->host = CreateWindowExW(0, kHostClass, L"", WS_POPUP, 0, 0, 800, 600, NULL, NULL,
                                 GetModuleHandleW(NULL), NULL);
    if (view->host) {
        SetWindowLongPtrW(view->host, GWLP_USERDATA, (LONG_PTR)view);
    }
    start_webview(view);
    args->result = view;
}

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    CreateArgs args{cb, user, NULL};
    run_on_ui_sync(create_on_ui, &args);
    return args.result;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    if (view) view->nav_cb = cb;
}

static void destroy_on_ui(void *data) {
    cmp_webview *view = (cmp_webview *)data;
    if (view->webview) {
        view->webview->remove_NavigationStarting(view->nav_starting_token);
        view->webview->remove_NavigationCompleted(view->nav_completed_token);
        view->webview->remove_SourceChanged(view->source_changed_token);
        view->webview->remove_DocumentTitleChanged(view->title_token);
        view->webview->remove_HistoryChanged(view->history_token);
        view->webview->remove_WebMessageReceived(view->message_token);
        view->webview->Stop();
    }
    if (view->controller) {
        view->controller->Close();
        view->controller.Reset();
    }
    view->webview.Reset();
    if (view->host) {
        DestroyWindow(view->host);
        view->host = NULL;
    }
    delete view;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    run_on_ui_sync(destroy_on_ui, view);
}

struct LoadUrlArgs {
    cmp_webview *view;
    std::string url;
    std::string headers;
};
static void load_url_on_ui(void *data) {
    LoadUrlArgs *args = (LoadUrlArgs *)data;
    PendingOp op{PendingOp::LoadUrl, args->url, args->headers, 0};
    queue_or_run(args->view, std::move(op));
    delete args;
}
void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers) {
    if (!view) return;
    auto *args = new LoadUrlArgs{view, url ? url : "about:blank", headers ? headers : ""};
    run_on_ui_async(load_url_on_ui, args);
}

struct LoadHtmlArgs {
    cmp_webview *view;
    std::string html;
    std::string base;
};
static void load_html_on_ui(void *data) {
    LoadHtmlArgs *args = (LoadHtmlArgs *)data;
    PendingOp op{PendingOp::LoadHtml, args->html, args->base, 0};
    queue_or_run(args->view, std::move(op));
    delete args;
}
void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url) {
    if (!view) return;
    auto *args = new LoadHtmlArgs{view, html ? html : "", base_url ? base_url : ""};
    run_on_ui_async(load_html_on_ui, args);
}

struct SimpleArgs {
    cmp_webview *view;
    PendingOp::Kind kind;
};
static void simple_on_ui(void *data) {
    SimpleArgs *args = (SimpleArgs *)data;
    PendingOp op{args->kind, "", "", 0};
    queue_or_run(args->view, std::move(op));
    delete args;
}
void cmp_webview_go_back(cmp_webview *view) {
    if (!view) return;
    run_on_ui_async(simple_on_ui, new SimpleArgs{view, PendingOp::GoBack});
}
void cmp_webview_go_forward(cmp_webview *view) {
    if (!view) return;
    run_on_ui_async(simple_on_ui, new SimpleArgs{view, PendingOp::GoForward});
}
void cmp_webview_reload(cmp_webview *view) {
    if (!view) return;
    run_on_ui_async(simple_on_ui, new SimpleArgs{view, PendingOp::Reload});
}
void cmp_webview_stop(cmp_webview *view) {
    if (!view) return;
    run_on_ui_async(simple_on_ui, new SimpleArgs{view, PendingOp::Stop});
}

struct EvalArgs {
    cmp_webview *view;
    std::string script;
    int request_id;
};
static void eval_on_ui(void *data) {
    EvalArgs *args = (EvalArgs *)data;
    PendingOp op{PendingOp::Eval, args->script, "", args->request_id};
    queue_or_run(args->view, std::move(op));
    delete args;
}
void cmp_webview_eval(cmp_webview *view, const char *script, int request_id) {
    if (!view) return;
    run_on_ui_async(eval_on_ui, new EvalArgs{view, script ? script : "", request_id});
}

struct NameArgs {
    cmp_webview *view;
    std::string name;
    int add;
};
static void handler_on_ui(void *data) {
    NameArgs *args = (NameArgs *)data;
    if (args->add) {
        if (!args->view->ready) args->view->js_handlers.push_back(args->name);
        else {
            PendingOp op{PendingOp::AddHandler, args->name, "", 0};
            run_op(args->view, op);
        }
    } else {
        PendingOp op{PendingOp::RemoveHandler, args->name, "", 0};
        queue_or_run(args->view, std::move(op));
    }
    delete args;
}
void cmp_webview_add_js_handler(cmp_webview *view, const char *name) {
    if (!view) return;
    run_on_ui_async(handler_on_ui, new NameArgs{view, name ? name : "", 1});
}
void cmp_webview_remove_js_handler(cmp_webview *view, const char *name) {
    if (!view) return;
    run_on_ui_async(handler_on_ui, new NameArgs{view, name ? name : "", 0});
}

struct AttachArgs {
    cmp_webview *view;
    HWND parent;
};
static void attach_on_ui(void *data) {
    AttachArgs *args = (AttachArgs *)data;
    cmp_webview *view = args->view;
    view->parent = args->parent;
    view->attached = 1;
    if (view->host && view->parent) {
        SetParent(view->host, view->parent);
        LONG style = GetWindowLongW(view->host, GWL_STYLE);
        style = (style & ~WS_POPUP) | WS_CHILD | WS_VISIBLE;
        SetWindowLongW(view->host, GWL_STYLE, style);
        SetWindowPos(view->host, HWND_TOP, 0, 0, view->width, view->height,
                     SWP_SHOWWINDOW | SWP_FRAMECHANGED);
        ShowWindow(view->host, SW_SHOW);
    }
    if (view->controller) {
        view->controller->put_IsVisible(TRUE);
        resize_controller(view);
    }
    delete args;
}
void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid) {
    if (!view) return;
    run_on_ui_sync(attach_on_ui, new AttachArgs{view, (HWND)(uintptr_t)parent_xid});
}

static void detach_on_ui(void *data) {
    cmp_webview *view = (cmp_webview *)data;
    view->attached = 0;
    if (view->controller) view->controller->put_IsVisible(FALSE);
    if (view->host) {
        ShowWindow(view->host, SW_HIDE);
        SetParent(view->host, NULL);
        LONG style = GetWindowLongW(view->host, GWL_STYLE);
        style = (style & ~(WS_CHILD | WS_VISIBLE)) | WS_POPUP;
        SetWindowLongW(view->host, GWL_STYLE, style);
    }
    view->parent = NULL;
}
void cmp_webview_detach(cmp_webview *view) {
    if (!view) return;
    run_on_ui_sync(detach_on_ui, view);
}

struct ResizeArgs {
    cmp_webview *view;
    int width;
    int height;
};
static void resize_on_ui(void *data) {
    ResizeArgs *args = (ResizeArgs *)data;
    cmp_webview *view = args->view;
    view->width = args->width > 0 ? args->width : 1;
    view->height = args->height > 0 ? args->height : 1;
    if (view->host) {
        MoveWindow(view->host, 0, 0, view->width, view->height, TRUE);
    }
    resize_controller(view);
    delete args;
}
void cmp_webview_resize(cmp_webview *view, int width, int height) {
    if (!view) return;
    run_on_ui_async(resize_on_ui, new ResizeArgs{view, width, height});
}

void cmp_webview_set_bounds(cmp_webview *view, int x, int y, int width, int height) {
    (void)x;
    (void)y;
    /* Windows Canvas has its own child HWND positioned by AWT. */
    cmp_webview_resize(view, width, height);
}

void *cmp_webview_native_handle(cmp_webview *view) {
    return view ? view->host : NULL;
}

const char *cmp_webview_engine_name(void) {
    return "WebView2";
}

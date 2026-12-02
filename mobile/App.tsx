import { useEffect, useRef, useState } from "react";
import {
  ActivityIndicator,
  AppState,
  Linking,
  BackHandler,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  View,
} from "react-native";
import { SafeAreaProvider, SafeAreaView } from "react-native-safe-area-context";
import { StatusBar } from "expo-status-bar";
import { WebView } from "react-native-webview";
import embeddedWeb from "./embeddedWeb";
import { readReminders, reminderPermission, subscribeToReminderOpens, syncReminders, testReminder } from "./reminders";
import { updateWidgetSession, updateWidgetSnapshot } from "./widget";

const embedded = Platform.OS === "android" && Boolean(embeddedWeb);
const WEB_URL = embedded ? "https://dotodo.invalid/" :
  process.env.EXPO_PUBLIC_WEB_URL ||
  (Platform.OS === "android"
    ? "http://10.0.2.2:5173"
    : "http://localhost:5173");
const origin = new URL(WEB_URL).origin;
const deployed = process.env.EXPO_PUBLIC_DOTODO_DEPLOYED === "1";
const webSource = embedded ? { html: embeddedWeb, baseUrl: WEB_URL } : { uri: WEB_URL };
function isAppUrl(url: string) {
  return url === origin || url.startsWith(`${origin}/`);
}
export default function App() {
  const web = useRef<WebView>(null);
  const [canGoBack, setCanGoBack] = useState(false);
  const [appCanGoBack, setAppCanGoBack] = useState(false);
  const [dark, setDark] = useState(false);
  const [failed, setFailed] = useState(false);
  const widgetToken = useRef<string | null>(null);
  const pendingAuthTicket = useRef<string | null>(null);
  const webReady = useRef(false);
  const latestReminders = useRef<ReturnType<typeof readReminders>>(null);
  const reminderQueue = useRef(Promise.resolve());
  const pendingTask = useRef<string | null>(null);
  const pendingWidget = useRef<{ action: string; taskId: string; category: string } | null>(null);
  const permissionAsked = useRef(false);
  useEffect(() => {
    function receive(url: string | null) {
      if (!url) return;
      try {
        const link = new URL(url);
        if (link.protocol === "dotodo:" && link.hostname === "auth") {
          const ticket = link.searchParams.get("ticket");
          if (ticket && /^[A-Za-z0-9_-]{20,100}$/.test(ticket)) {
            pendingAuthTicket.current = ticket;
            claimKakaoTicket();
          }
          return;
        }
        if (link.protocol !== "dotodo:" || link.hostname !== "widget") return;
        const action = link.pathname.slice(1);
        if (!["today", "add", "task"].includes(action)) return;
        pendingWidget.current = { action, taskId: link.searchParams.get("task") || "", category: link.searchParams.get("category") || "all" };
        emit("dotodo:widget-open", pendingWidget.current);
      } catch { /* Ignore unrelated links. */ }
    }
    void Linking.getInitialURL().then(receive);
    const subscription = Linking.addEventListener("url", ({ url }) => receive(url));
    return () => subscription.remove();
  }, []);
  function emit(name: string, detail: unknown) {
    web.current?.injectJavaScript(
      `window.dispatchEvent(new CustomEvent(${JSON.stringify(name)}, {detail: ${JSON.stringify(detail)}})); true;`
    );
  }
  function claimKakaoTicket() {
    const ticket = pendingAuthTicket.current;
    if (!ticket || !web.current || !webReady.current) return;
    pendingAuthTicket.current = null;
    const endpoint = new URL("api/auth/kakao/mobile-exchange", WEB_URL).toString();
    web.current.injectJavaScript(`(async () => {
      try {
        const response = await fetch(${JSON.stringify(endpoint)}, {
          method: "POST", credentials: "same-origin",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ ticket: ${JSON.stringify(ticket)} })
        });
        if (!response.ok) throw new Error();
        window.location.replace(${JSON.stringify(WEB_URL)});
      } catch { window.alert("카카오 로그인을 완료하지 못했어요. 다시 시도해 주세요."); }
    })(); true;`);
  }
  function revokeWidgetToken(token: string) {
    void fetch(new URL("api/auth/logout", WEB_URL).toString(), {
      method: "POST", headers: { Authorization: `Bearer ${token}` },
    }).catch(() => {});
  }
  function reconcile(requestPermission = false) {
    reminderQueue.current = reminderQueue.current.then(async () => {
      const permission = await reminderPermission(requestPermission);
      emit("dotodo:reminder-status", permission);
      if (latestReminders.current) {
        await syncReminders(latestReminders.current, permission === "granted");
      }
    }).catch(() => {
      emit("dotodo:reminder-status", "error");
    });
  }
  useEffect(() => {
    const unsubscribe = subscribeToReminderOpens((id) => {
      pendingTask.current = id;
      emit("dotodo:open-reminder", id);
    });
    const appState = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        reconcile();
        emit("dotodo:refresh-reminders", null);
        emit("dotodo:widget-refresh", null);
      }
    });
    return () => {
      unsubscribe();
      appState.remove();
    };
  }, []);
  useEffect(() => {
    const subscription = BackHandler.addEventListener(
      "hardwareBackPress",
      () => {
        if (appCanGoBack) {
          web.current?.injectJavaScript(
            "window.dispatchEvent(new Event('dotodo:back')); true;"
          );
          return true;
        }
        if (canGoBack) {
          web.current?.goBack();
          return true;
        }
        return false;
      }
    );
    return () => subscription.remove();
  }, [canGoBack, appCanGoBack]);
  return (
    <SafeAreaProvider>
      <SafeAreaView
        style={[styles.root, { backgroundColor: dark ? "#202733" : "#ffffff" }]}
        edges={["top", "bottom"]}
      >
        <StatusBar style={dark ? "light" : "dark"} />
        {failed ? (
          <View style={styles.center}>
            <Text style={styles.brand}>dotodo.</Text>
            <Text style={styles.title}>화면을 불러오지 못했어요</Text>
            <Text style={styles.description}>
              {embedded ? "다시 시도해 주세요." : "웹 서버와 네트워크 연결을 확인해 주세요."}
            </Text>
            <Pressable
              accessibilityRole="button"
              style={styles.retry}
              onPress={() => setFailed(false)}
            >
              <Text style={styles.retryText}>다시 시도</Text>
            </Pressable>
          </View>
        ) : (
          <WebView
            ref={web}
            source={webSource}
            style={styles.web}
            originWhitelist={[origin]}
            sharedCookiesEnabled
            onShouldStartLoadWithRequest={(request) =>
              request.url === "about:blank" || isAppUrl(request.url)
            }
            onNavigationStateChange={(state) => setCanGoBack(state.canGoBack)}
            onLoadStart={() => { webReady.current = false; }}
            onLoadEnd={() => { webReady.current = true; claimKakaoTicket(); }}
            onMessage={(event) => {
              try {
                if (!isAppUrl(event.nativeEvent.url)) return;
                const message = JSON.parse(event.nativeEvent.data);
                if (message.type === "DOTODO_STATE") {
                  setAppCanGoBack(message.canGoBack === true);
                  setDark(message.dark === true);
                } else if (message.type === "DOTODO_REMINDERS") {
                  const reminders = readReminders(message.reminders);
                  if (!reminders) return;
                  latestReminders.current = reminders;
                  const ask = reminders.length > 0 && !permissionAsked.current;
                  if (ask) permissionAsked.current = true;
                  reconcile(ask);
                  if (pendingTask.current) emit("dotodo:open-reminder", pendingTask.current);
                } else if (message.type === "DOTODO_REMINDER_OPENED" &&
                    pendingTask.current === message.taskId) {
                  pendingTask.current = null;
                } else if (message.type === "DOTODO_REMINDER_STATUS") {
                  reconcile();
                } else if (message.type === "DOTODO_REMINDER_PERMISSION") {
                  reconcile(true);
                } else if (message.type === "DOTODO_REMINDER_TEST") {
                  reminderQueue.current = reminderQueue.current.then(async () => {
                    const permission = await reminderPermission(true);
                    emit("dotodo:reminder-status", permission);
                    if (permission !== "granted") {
                      emit("dotodo:reminder-test", "알림 권한을 허용해 주세요.");
                      return;
                    }
                    await testReminder();
                    emit("dotodo:reminder-test", "5초 뒤 테스트 알림이 도착해요.");
                  }).catch(() => emit("dotodo:reminder-test", "알림 예약에 실패했어요. 기기 알림 설정을 확인해 주세요."));
                } else if (message.type === "DOTODO_WIDGET_SESSION" && deployed &&
                    typeof message.username === "string" && typeof message.token === "string") {
                  if (widgetToken.current && widgetToken.current !== message.token)
                    revokeWidgetToken(widgetToken.current);
                  widgetToken.current = message.token;
                  void updateWidgetSession(WEB_URL, { username: message.username, token: message.token })
                    .catch(() => emit("dotodo:session-error", "위젯 로그인 연결에 실패했어요."));
                } else if (message.type === "DOTODO_WIDGET_CLEAR" && deployed) {
                  if (widgetToken.current) revokeWidgetToken(widgetToken.current);
                  widgetToken.current = null;
                  void updateWidgetSession(WEB_URL);
                  latestReminders.current = null;
                } else if (message.type === "DOTODO_WIDGET_SYNC" && deployed && widgetToken.current) {
                  void updateWidgetSnapshot(message.workspace)
                    .catch(() => emit("dotodo:session-error", "위젯 갱신에 실패했어요. 앱을 다시 열어 주세요."));
                } else if (message.type === "DOTODO_KAKAO_LOGIN" && deployed) {
                  void Linking.openURL(new URL("api/auth/kakao/start?mobile=true", WEB_URL).toString());
                } else if (message.type === "DOTODO_WIDGET_READY") {
                  if (pendingWidget.current) emit("dotodo:widget-open", pendingWidget.current);
                } else if (message.type === "DOTODO_WIDGET_OPENED") {
                  pendingWidget.current = null;
                } else if (message.type === "DOTODO_REMINDER_SETTINGS") {
                  void Linking.openSettings().catch(() => emit("dotodo:reminder-status", "error"));
                }
              } catch {
                /* Ignore malformed messages from the web view. */
              }
            }}
            onError={() => setFailed(true)}
            onHttpError={(event) => {
              const { statusCode, url } = event.nativeEvent;
              if (statusCode >= 400 && (!deployed || url === WEB_URL)) {
                setFailed(true);
              }
            }}
            startInLoadingState
            renderLoading={() => (
              <View style={[StyleSheet.absoluteFillObject, styles.center]}>
                <Text style={styles.brand}>dotodo.</Text>
                <ActivityIndicator color="#4776e6" />
              </View>
            )}
            javaScriptEnabled
            domStorageEnabled
            setSupportMultipleWindows={false}
          />
        )}
      </SafeAreaView>
    </SafeAreaProvider>
  );
}
const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: "#ffffff" },
  web: { flex: 1, backgroundColor: "#ffffff" },
  center: {
    flex: 1,
    justifyContent: "center",
    alignItems: "center",
    backgroundColor: "#ffffff",
    gap: 18,
    padding: 24,
  },
  brand: {
    fontSize: 36,
    fontWeight: "800",
    color: "#4776e6",
    letterSpacing: -1.5,
    marginBottom: 12,
  },
  title: { fontSize: 17, color: "#34405a", fontWeight: "600" },
  description: { fontSize: 12, color: "#929bad", textAlign: "center" },
  retry: {
    backgroundColor: "#4776e6",
    borderRadius: 8,
    paddingHorizontal: 26,
    paddingVertical: 12,
  },
  retryText: { color: "#fff", fontSize: 13 },
  disabled: { opacity: 0.6 },
  remember: { flexDirection: "row", alignItems: "center", justifyContent: "space-between", width: "100%", maxWidth: 360 },
  input: {
    width: "100%",
    maxWidth: 360,
    borderWidth: 1,
    borderColor: "#c9d2e7",
    borderRadius: 8,
    paddingHorizontal: 14,
    paddingVertical: 12,
    color: "#202733",
  },
});

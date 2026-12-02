import { useEffect, useState, type FormEvent } from "react";
import { authApi, authBase, type Account } from "./auth";
import "./account.css";

const savedIdKey = "dotodo.saved-login-id";

export default function AccountGate({ onAuthenticated }: { onAuthenticated: (account: Account) => void }) {
  const [checking, setChecking] = useState(true);
  const [mode, setMode] = useState<"login" | "register">("login");
  const [username, setUsername] = useState(() => localStorage.getItem(savedIdKey) || "");
  const [password, setPassword] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [rememberId, setRememberId] = useState(() => Boolean(localStorage.getItem(savedIdKey)));
  const [rememberLogin, setRememberLogin] = useState(true);
  const [kakaoEnabled, setKakaoEnabled] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    let active = true;
    void authApi.me().then((account) => {
      if (active && account) onAuthenticated(account);
    }).catch((reason) => {
      if (active) setError(reason instanceof Error ? reason.message : "서버에 연결할 수 없어요.");
    }).finally(() => { if (active) setChecking(false); });
    void fetch(`${authBase}/config`).then((response) => response.json())
      .then((config) => { if (active) setKakaoEnabled(Boolean(config.kakaoEnabled)); })
      .catch(() => {});
    return () => { active = false; };
  }, [onAuthenticated]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      const account = mode === "login"
        ? await authApi.login(username.trim(), password, rememberLogin)
        : await authApi.register(username.trim(), password, displayName.trim(), rememberLogin);
      if (!account) throw new Error("로그인을 완료하지 못했어요.");
      if (rememberId) localStorage.setItem(savedIdKey, account.username);
      else localStorage.removeItem(savedIdKey);
      onAuthenticated(account);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "로그인에 실패했어요.");
    } finally {
      setBusy(false);
    }
  }

  return <main className="account-screen">
    <div className="account-panel">
      <div className="account-mark" aria-hidden="true">✓</div>
      <h1>dotodo.</h1>
      <p className="account-subtitle">하루를 정리하는 나만의 공간</p>
      {checking ? <p role="status">로그인 상태를 확인하고 있어요…</p> : <div className="account-card">
        <div className="account-tabs" role="tablist" aria-label="계정">
          <button type="button" aria-selected={mode === "login"} onClick={() => { setMode("login"); setError(""); }}>로그인</button>
          <button type="button" aria-selected={mode === "register"} onClick={() => { setMode("register"); setError(""); }}>회원가입</button>
        </div>
        <form onSubmit={(event) => { void submit(event); }}>
          {mode === "register" && <label>이름
            <input value={displayName} onChange={(event) => setDisplayName(event.target.value)} autoComplete="name" maxLength={40} required />
          </label>}
          <label>아이디
            <input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" minLength={3} maxLength={32} required />
          </label>
          <label>비밀번호
            <input value={password} onChange={(event) => setPassword(event.target.value)} type="password"
              autoComplete={mode === "login" ? "current-password" : "new-password"} minLength={mode === "register" ? 8 : undefined} required />
          </label>
          <div className="account-options">
            <label><input type="checkbox" checked={rememberId} onChange={(event) => setRememberId(event.target.checked)} /> 아이디 저장</label>
            <label><input type="checkbox" checked={rememberLogin} onChange={(event) => setRememberLogin(event.target.checked)} /> 로그인 유지</label>
          </div>
          {error && <p className="account-error" role="alert">{error}</p>}
          <button className="account-primary" disabled={busy} type="submit">{busy ? "처리하는 중…" : mode === "login" ? "로그인" : "회원가입"}</button>
        </form>
        <button className="account-kakao" type="button" disabled={!kakaoEnabled}
          onClick={() => window.dotodoDesktop ? void window.dotodoDesktop.kakaoLogin()
            : window.ReactNativeWebView ? window.ReactNativeWebView.postMessage(JSON.stringify({ type: "DOTODO_KAKAO_LOGIN" }))
            : window.location.assign(`${authBase}/kakao/start`)}>카카오로 로그인</button>
        {!kakaoEnabled && <p className="account-note">카카오 개발자 앱 설정 후 사용할 수 있어요.</p>}
        {window.dotodoDesktop && <button className="account-local" type="button" onClick={() => { void window.dotodoDesktop?.openLocal(); }}>기존 로컬 데이터 열기</button>}
      </div>}
    </div>
  </main>;
}

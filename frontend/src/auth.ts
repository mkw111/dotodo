import { setCsrfToken } from "./api";

export const authBase = (import.meta.env.VITE_API_BASE_URL || "/api").replace(/\/$/, "") + "/auth";

export type Account = {
  username: string;
  displayName: string;
  kakao: boolean;
  remembered: boolean;
  csrfToken: string | null;
};

async function request(path: string, init?: RequestInit): Promise<Account | null> {
  let response: Response;
  try {
    response = await fetch(`${authBase}${path}`, {
      credentials: "same-origin",
      ...init,
      headers: { "Content-Type": "application/json", ...init?.headers },
    });
  } catch {
    throw new Error("서버에 연결할 수 없어요. 연결을 확인해 주세요.");
  }
  if (response.status === 401 && path === "/me") {
    setCsrfToken(null);
    return null;
  }
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new Error(body?.message || "요청을 처리하지 못했어요.");
  }
  if (response.status === 204) return null;
  const account = await response.json() as Account;
  setCsrfToken(account.csrfToken);
  return account;
}

export const authApi = {
  me: () => request("/me"),
  login: (username: string, password: string, remember: boolean) =>
    request("/login", { method: "POST", body: JSON.stringify({ username, password, remember }) }),
  register: (username: string, password: string, displayName: string, remember: boolean) =>
    request("/register", { method: "POST", body: JSON.stringify({ username, password, displayName, remember }) }),
  logout: async (csrf: string | null) => {
    await request("/logout", { method: "POST", headers: csrf ? { "X-Dotodo-CSRF": csrf } : {} });
    setCsrfToken(null);
  },
  update: (account: Account, input: { username: string; displayName: string; currentPassword?: string; newPassword?: string }) =>
    request("/me", { method: "PUT", headers: account.csrfToken ? { "X-Dotodo-CSRF": account.csrfToken } : {}, body: JSON.stringify(input) }),
  withdraw: async (account: Account, confirmation: string, password: string) => {
    await request("/me", { method: "DELETE", headers: account.csrfToken ? { "X-Dotodo-CSRF": account.csrfToken } : {}, body: JSON.stringify({ confirmation, password }) });
    setCsrfToken(null);
  },
  widgetToken: async (account: Account) => {
    const response = await fetch(`${authBase}/widget-token`, {
      method: "POST", credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-Dotodo-CSRF": account.csrfToken || "" },
    });
    if (!response.ok) throw new Error("위젯 로그인을 연결하지 못했어요.");
    return response.json() as Promise<{ username: string; token: string }>;
  },
};

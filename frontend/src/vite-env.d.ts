/// <reference types="vite/client" />
interface Window {
  ReactNativeWebView?: { postMessage(message: string): void };
  dotodoDesktop?: {
    openLocal(): Promise<boolean>;
    openLogin(): Promise<boolean>;
    kakaoLogin(): Promise<boolean>;
  };
}

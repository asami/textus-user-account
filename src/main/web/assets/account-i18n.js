(function (global) {
  "use strict";

  const storageKey = "textus.locale";
  const japanese = new Map([
    ["Textus User Account", "Textus ユーザーアカウント"],
    ["Sign in", "ログイン"],
    ["Create account", "アカウント作成"],
    ["Account", "アカウント"],
    ["Log out", "ログアウト"],
    ["Use your login name or email to continue to the application.", "ログイン名またはメールアドレスでアプリケーションを利用します。"],
    ["Login name or Email", "ログイン名またはメールアドレス"],
    ["Password", "パスワード"],
    ["Use the login name or email registered for your Textus account.", "Textusアカウントに登録したログイン名またはメールアドレスを入力します。"],
    ["Use the password registered for your Textus account.", "Textusアカウントに登録したパスワードを入力します。"],
    ["Forgot password?", "パスワードを忘れた場合"],
    ["Register a generic Textus account. Application-specific setup comes later.", "共通のTextusアカウントを登録します。アプリケーション固有の設定は登録後に行います。"],
    ["Full name", "氏名"],
    ["Title", "肩書き"],
    ["Login name", "ログイン名"],
    ["Email", "メールアドレス"],
    ["Phone number", "電話番号"],
    ["Locale", "ロケール"],
    ["Time zone", "タイムゾーン"],
    ["Address", "住所"],
    ["Postal code", "郵便番号"],
    ["Region / State", "都道府県・州"],
    ["City / Locality", "市区町村"],
    ["Street address", "住所"],
    ["Back to sign in", "ログインに戻る"],
    ["Review the highlighted fields and try again.", "入力内容を確認して、もう一度実行してください。"],
    ["Current account", "現在のアカウント"],
    ["Reset password", "パスワードを再設定"],
    ["Request password reset", "パスワード再設定を依頼"],
    ["Password reset", "パスワード再設定"],
    ["New password", "新しいパスワード"],
    ["Confirm password", "パスワードの確認"],
    ["Continue", "続ける"],
    ["Two-factor authentication", "二要素認証"],
    ["Verification code", "確認コード"],
    ["Verify", "確認"],
    ["No account information is available.", "アカウント情報を取得できません。"],
    ["Unable to reach the account service. Restart the local server and try again.", "アカウントサービスに接続できません。サーバーを確認して、もう一度実行してください。"],
    ["Sign-in did not return a session.", "ログイン結果にセッションが含まれていません。"],
    ["No session is available.", "利用可能なセッションがありません。"]
  ]);

  function localeOf() {
    const requested = new URLSearchParams(global.location.search).get("lang");
    if (requested === "ja" || requested === "en") {
      storeLocale(requested);
      return requested;
    }
    const stored = readLocale();
    if (stored === "ja" || stored === "en") {
      return stored;
    }
    const languages = Array.isArray(global.navigator.languages)
      ? global.navigator.languages
      : [global.navigator.language];
    return languages.some((value) => String(value || "").toLowerCase().startsWith("ja")) ? "ja" : "en";
  }

  function readLocale() {
    try {
      return global.localStorage.getItem(storageKey) || "";
    } catch (_) {
      return "";
    }
  }

  function storeLocale(locale) {
    try {
      global.localStorage.setItem(storageKey, locale);
    } catch (_) {
      // Browser storage can be unavailable in private and test contexts.
    }
  }

  function translated(value) {
    const direct = japanese.get(value);
    if (direct) {
      return direct;
    }
    return value
      .replace(/^Sign-in failed \((\d+)\)\.$/, "ログインに失敗しました（$1）。")
      .replace(/^Registration failed \((\d+)\)\.$/, "アカウント登録に失敗しました（$1）。")
      .replace(/^Request failed \((\d+)\)\.$/, "処理に失敗しました（$1）。");
  }

  function translateTextNode(node) {
    const parent = node.parentElement;
    if (!parent || ["SCRIPT", "STYLE", "TEXTAREA"].includes(parent.tagName)) {
      return;
    }
    const source = node.nodeValue || "";
    const text = source.trim();
    if (!text) {
      return;
    }
    const result = translated(text);
    if (result !== text) {
      node.nodeValue = source.replace(text, result);
    }
  }

  function translateTree(root) {
    if (root.nodeType === 3) {
      translateTextNode(root);
      return;
    }
    const walker = global.document.createTreeWalker(root, global.NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      translateTextNode(walker.currentNode);
    }
  }

  function localeHref(locale) {
    const url = new URL(global.location.href);
    url.searchParams.set("lang", locale);
    return url.pathname + url.search + url.hash;
  }

  function installLocaleSwitch(locale) {
    if (global.document.querySelector("[data-textus-locale-switch]")) {
      return;
    }
    const switcher = global.document.createElement("nav");
    switcher.className = "position-fixed top-0 end-0 m-3 btn-group btn-group-sm";
    switcher.setAttribute("aria-label", locale === "ja" ? "表示言語" : "Display language");
    switcher.dataset.textusLocaleSwitch = "true";
    switcher.innerHTML = ["ja", "en"].map((value) =>
      '<a class="btn ' + (value === locale ? "btn-primary" : "btn-outline-secondary") + '" href="' +
      localeHref(value) + '">' + (value === "ja" ? "日本語" : "English") + "</a>"
    ).join("");
    global.document.body.appendChild(switcher);
  }

  function apply() {
    const locale = localeOf();
    global.document.documentElement.lang = locale;
    installLocaleSwitch(locale);
    if (locale !== "ja") {
      return;
    }
    global.document.title = translated(global.document.title);
    translateTree(global.document.body);
    const observer = new MutationObserver((mutations) => {
      mutations.forEach((mutation) => mutation.addedNodes.forEach(translateTree));
    });
    observer.observe(global.document.body, { childList: true, subtree: true });
  }

  const api = { localeOf, translated };
  if (typeof module !== "undefined" && module.exports) {
    module.exports = api;
  }
  if (global.document) {
    if (global.document.readyState === "loading") {
      global.document.addEventListener("DOMContentLoaded", apply, { once: true });
    } else {
      apply();
    }
  }
})(typeof window !== "undefined" ? window : globalThis);

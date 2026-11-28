"use strict";

/*
 * Public diploma verification page.
 * Security rules: text is written with textContent only (never parsed as HTML), no inline script or style (strict CSP),
 * no cookie or token sent, no storage of the diploma, server details never displayed.
 */
(() => {
  const MAX_INPUT_LENGTH = 4096;
  const TIMEOUT_MS = 10000;
  const API_URL = "https://api." + location.hostname.replace(/^www\./, "") + "/api/verify";

  const MESSAGES = {
    AUTHENTIC: ["authentic", "Diplôme authentique : la signature de l'établissement est valide."],
    FORGED: ["forged", "Diplôme falsifié : les données ou la signature ont été modifiées."],
    UNDETERMINED: ["undetermined", "Vérification impossible : le diplôme ne peut pas être confirmé."]
  };
  const INVALID_INPUT = ["undetermined", "Format non reconnu : collez le diplôme numérique complet."];
  const SERVICE_ERROR = ["undetermined", "Service indisponible : réessayez plus tard."];

  const form = document.getElementById("verify-form");
  const input = document.getElementById("diploma");
  const button = document.getElementById("verify-button");
  const result = document.getElementById("result");

  function show([cssClass, text]) {
    result.className = cssClass;
    result.textContent = text;
    result.hidden = false;
  }

  function parseDiploma(text) {
    if (text.length === 0 || text.length > MAX_INPUT_LENGTH) {
      return null;
    }
    try {
      const value = JSON.parse(text);
      return value !== null && typeof value === "object" && !Array.isArray(value) ? value : null;
    } catch {
      return null;
    }
  }

  async function verify(diploma) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
    try {
      const response = await fetch(API_URL, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(diploma),
        credentials: "omit",
        cache: "no-store",
        referrerPolicy: "no-referrer",
        signal: controller.signal
      });
      if (response.status === 400) {
        return INVALID_INPUT;
      }
      if (!response.ok) {
        return SERVICE_ERROR;
      }
      const answer = await response.json();
      return Object.hasOwn(MESSAGES, answer.verdict) ? MESSAGES[answer.verdict] : SERVICE_ERROR;
    } catch {
      return SERVICE_ERROR;
    } finally {
      clearTimeout(timer);
    }
  }

  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const diploma = parseDiploma(input.value.trim());
    if (diploma === null) {
      show(INVALID_INPUT);
      return;
    }
    button.disabled = true;
    show(await verify(diploma));
    button.disabled = false;
  });
})();
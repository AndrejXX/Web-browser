(function() {
  if (window.__hudInjected) return;
  window.__hudInjected = true;

  const host = (location.hostname || '').replace(/^www\./, '');
  const isInternal = location.protocol === 'file:' || !host;

  function getConfig() {
    try {
      if (window.HudBridge && typeof window.HudBridge.getConfig === 'function') {
        return JSON.parse(window.HudBridge.getConfig(host));
      }
    } catch (e) {}
    return {
      cookieKiller: true,
      forceDark: true,
      forceDarkSmart: true,
      backgroundPlay: true,
      targetLang: 'hr',
      blockedSelectors: []
    };
  }

  const cfg = getConfig();

  // ---------------------------------------------------------------------------
  // 1. BACKGROUND PLAY
  // ---------------------------------------------------------------------------
  if (cfg.backgroundPlay && !isInternal) {
    try {
      Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
      Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
      document.addEventListener('visibilitychange', function(e) {
        e.stopImmediatePropagation();
      }, true);
    } catch (e) {}
  }

  // ---------------------------------------------------------------------------
  // 2. CUSTOM BLOCKED ELEMENTS (Per-Domain Persistent CSS Rules)
  // ---------------------------------------------------------------------------
  function applyBlockedSelectors(selectors) {
    let st = document.getElementById('__hud_block_style');
    if (!st) {
      st = document.createElement('style');
      st.id = '__hud_block_style';
      (document.head || document.documentElement).appendChild(st);
    }
    if (!Array.isArray(selectors) || selectors.length === 0) {
      st.textContent = '';
      return;
    }
    const rules = selectors
      .filter(s => typeof s === 'string' && s.trim().length > 0)
      .map(s => s + ' { display: none !important; visibility: hidden !important; pointer-events: none !important; }');
    st.textContent = rules.join('\n');
  }

  if (!isInternal && cfg.blockedSelectors && cfg.blockedSelectors.length > 0) {
    applyBlockedSelectors(cfg.blockedSelectors);
  }
  window.__hudApplySelectors = applyBlockedSelectors;

  // ---------------------------------------------------------------------------
  // 3. AUTO COOKIE-BANNER KILLER
  // ---------------------------------------------------------------------------
  if (cfg.cookieKiller && !isInternal) {
    const cookieStyle = document.createElement('style');
    cookieStyle.id = '__hud_cookie_killer';
    cookieStyle.textContent = [
      '#onetrust-consent-sdk', '#onetrust-banner-sdk', '.onetrust-pc-dark-filter',
      '#CybotCookiebotDialog', '#CybotCookiebotDialogBodyUnderlay',
      '#didomi-host', '.didomi-popup-backdrop',
      '.qc-cmp2-container', '#qc-cmp2-main', '#usercentrics-root',
      '.fc-consent-root', '.fc-dialog-overlay',
      '#cookie-law-info-bar', '.cky-consent-container',
      '.cc-window', '.cc-banner', '#cookie-notice', '#cookieNotice', '#cookieBanner',
      '.cookie-banner', '.cookie-consent', '.cookie-popup', '.cookie-modal',
      '.gdpr-banner', '#gdpr-cookie-message',
      '#truste-consent-track', '.truste_overlay', '.truste_box_overlay',
      '#sp_message_container_0', 'div[id^="sp_message_container_"]',
      '.cmp-root', '#cmpbox', '#cmpbox2'
    ].join(',\n') + ' { display: none !important; visibility: hidden !important; opacity: 0 !important; pointer-events: none !important; }';
    (document.head || document.documentElement).appendChild(cookieStyle);

    let checks = 0;
    const unlockScroll = setInterval(function() {
      checks++;
      try {
        const htmlSt = getComputedStyle(document.documentElement);
        const bodySt = document.body ? getComputedStyle(document.body) : null;
        if (htmlSt.overflow === 'hidden' || htmlSt.overflowY === 'hidden') {
          document.documentElement.style.setProperty('overflow', 'auto', 'important');
        }
        if (bodySt && (bodySt.overflow === 'hidden' || bodySt.overflowY === 'hidden')) {
          document.body.style.setProperty('overflow', 'auto', 'important');
          document.body.style.setProperty('position', 'static', 'important');
        }
      } catch (e) {}
      if (checks >= 12) clearInterval(unlockScroll);
    }, 500);
  }

  // ---------------------------------------------------------------------------
  // 4. SMART FORCE DARK MODE (DARKEN WEBSITES WITHOUT NATIVE DARK MODE)
  // ---------------------------------------------------------------------------
  function parseColorRgba(colorStr) {
    if (!colorStr || colorStr === 'transparent') return null;
    const m = colorStr.match(/rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)(?:\s*,\s*([\d.]+))?\s*\)/i);
    if (!m) return null;
    const a = m[4] !== undefined ? parseFloat(m[4]) : 1;
    if (isNaN(a) || a < 0.15) return null;
    return { r: parseFloat(m[1]), g: parseFloat(m[2]), b: parseFloat(m[3]), a: a };
  }

  function colorLuminance(rgb) {
    return 0.299 * rgb.r + 0.587 * rgb.g + 0.114 * rgb.b;
  }

  function isPageAlreadyDark() {
    try {
      const metaCs = document.querySelector('meta[name="color-scheme"]');
      if (metaCs) {
        const content = (metaCs.getAttribute('content') || '').toLowerCase().trim();
        if (content === 'dark' || content === 'only dark') return true;
      }

      const checkEls = [];
      if (document.body) checkEls.push(document.body);
      if (document.documentElement) checkEls.push(document.documentElement);

      const mainEl = document.querySelector('main, #app, #root, [role="main"], .app, .wrapper');
      if (mainEl) checkEls.push(mainEl);

      for (let i = 0; i < checkEls.length; i++) {
        const el = checkEls[i];
        const bg = parseColorRgba(getComputedStyle(el).backgroundColor);
        if (bg) {
          return colorLuminance(bg) < 118;
        }
      }

      // Check text color fallback: if body text is very bright, background is likely dark via image/gradient
      if (document.body) {
        const fg = parseColorRgba(getComputedStyle(document.body).color);
        if (fg && colorLuminance(fg) > 195) {
          return true;
        }
      }
    } catch (e) {}
    return false;
  }

  const FORCE_DARK_CSS =
    'html { color-scheme: dark !important; background-color: #ffffff !important; filter: invert(0.92) hue-rotate(180deg) contrast(0.96) !important; }' +
    'body { background-color: transparent; }' +
    'img, video, canvas, iframe, embed, object, svg image, [style*="background-image"] { filter: invert(1) hue-rotate(180deg) !important; }' +
    '[style*="background-image"] img, [style*="background-image"] video, [style*="background-image"] canvas, [style*="background-image"] [style*="background-image"] { filter: none !important; }' +
    '#__hud_picker_bar, #__hud_picker_box, #__hud_trans_btn, #__hud_trans_card, #__hud_reader_overlay, #__hud_autofill_btn { filter: invert(1) hue-rotate(180deg) !important; }';

  let hudDarkDesired = false;
  let hudDarkSmart = true;

  window.__hudSetForceDark = function(enabled, smartMode) {
    hudDarkDesired = Boolean(enabled);
    hudDarkSmart = smartMode !== false;

    const existing = document.getElementById('__hud_force_dark');
    if (existing) existing.remove();

    if (!hudDarkDesired || isInternal) {
      return 'off';
    }

    if (hudDarkSmart && isPageAlreadyDark()) {
      return 'skipped_native_dark';
    }

    const st = document.createElement('style');
    st.id = '__hud_force_dark';
    st.textContent = FORCE_DARK_CSS;
    (document.head || document.documentElement).appendChild(st);
    return 'darkened';
  };

  if (cfg.forceDark && !isInternal) {
    window.__hudSetForceDark(true, cfg.forceDarkSmart !== false);
    // Re-evaluate once after SPA/JS hydration in case the site applies its own dark class slightly later
    setTimeout(function() {
      if (hudDarkDesired && hudDarkSmart) {
        window.__hudSetForceDark(true, true);
      }
    }, 700);
    setTimeout(function() {
      if (hudDarkDesired && hudDarkSmart) {
        window.__hudSetForceDark(true, true);
      }
    }, 1800);
  }

  // ---------------------------------------------------------------------------
  // 5. BUILT-IN PASSWORD MANAGER (AUTO-DETECT SAVE + ONE-TAP AUTOFILL)
  // ---------------------------------------------------------------------------
  function setNativeInputValue(input, val) {
    if (!input) return;
    try {
      const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
      setter.call(input, val);
    } catch (e) {
      input.value = val;
    }
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('change', { bubbles: true }));
  }

  function isVisibleInput(el) {
    if (!el || el.disabled || el.type === 'hidden') return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }

  function findPasswordAndUserInputs(scope) {
    const root = scope || document;
    const passInputs = Array.from(root.querySelectorAll('input[type="password"]')).filter(isVisibleInput);
    if (passInputs.length === 0) return null;
    const passEl = passInputs[0];

    const form = passEl.form || passEl.closest('form') || document;
    const candidates = Array.from(form.querySelectorAll('input[type="email"], input[type="text"], input[type="tel"], input:not([type])'))
      .filter(el => isVisibleInput(el) && el !== passEl);

    let userEl = null;
    for (let i = 0; i < candidates.length; i++) {
      const el = candidates[i];
      const hint = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.autocomplete || '') + ' ' + (el.placeholder || '')).toLowerCase();
      if (/(user|mail|login|account|korisni|ime|phone|tel)/.test(hint)) {
        userEl = el;
        break;
      }
    }
    if (!userEl && candidates.length > 0) {
      const allInputs = Array.from(form.querySelectorAll('input')).filter(isVisibleInput);
      const pIdx = allInputs.indexOf(passEl);
      for (let i = pIdx - 1; i >= 0; i--) {
        const t = (allInputs[i].type || 'text').toLowerCase();
        if (t === 'text' || t === 'email' || t === 'tel') {
          userEl = allInputs[i];
          break;
        }
      }
      if (!userEl) userEl = candidates[0];
    }
    return { userEl: userEl, passEl: passEl };
  }

  window.__hudFillCredentials = function(username, password) {
    const pair = findPasswordAndUserInputs(document);
    if (!pair) return false;
    if (pair.userEl && username) setNativeInputValue(pair.userEl, username);
    if (pair.passEl && password) setNativeInputValue(pair.passEl, password);
    const btn = document.getElementById('__hud_autofill_btn');
    if (btn) btn.remove();
    return true;
  };

  let lastOfferedCred = '';
  function captureLoginAttempt(scope) {
    if (isInternal) return;
    const pair = findPasswordAndUserInputs(scope || document);
    if (!pair || !pair.passEl) return;
    const pass = (pair.passEl.value || '').trim();
    const user = pair.userEl ? (pair.userEl.value || '').trim() : '';
    if (pass.length < 2) return;
    const key = host + '|' + user + '|' + pass;
    if (key === lastOfferedCred) return;
    lastOfferedCred = key;
    if (window.HudBridge && typeof window.HudBridge.offerSavePassword === 'function') {
      try { window.HudBridge.offerSavePassword(host, user, pass); } catch (e) {}
    }
  }

  let autofillBtn = null;
  function checkAutofillPrompt() {
    if (isInternal) return;
    const pair = findPasswordAndUserInputs(document);
    if (!pair) {
      if (autofillBtn) { autofillBtn.remove(); autofillBtn = null; }
      return;
    }
    if (!window.HudBridge || typeof window.HudBridge.getCredentialsForHost !== 'function') return;
    try {
      const creds = JSON.parse(window.HudBridge.getCredentialsForHost(host));
      if (!Array.isArray(creds) || creds.length === 0) return;
      if (autofillBtn) return;

      autofillBtn = document.createElement('button');
      autofillBtn.id = '__hud_autofill_btn';
      autofillBtn.type = 'button';
      const label = creds.length === 1
        ? ('🔑 Popuni (' + (creds[0].username || host).slice(0, 18) + ')')
        : ('🔑 Lozinke (' + creds.length + ')');
      autofillBtn.textContent = label;
      autofillBtn.style.cssText =
        'position:fixed;left:14px;bottom:14px;z-index:2147483647;' +
        'height:36px;padding:0 14px;border-radius:999px;border:1px solid #38bdf8;' +
        'background:#0b1117;color:#38bdf8;font-family:-apple-system,Roboto,sans-serif;' +
        'font-size:12px;font-weight:900;box-shadow:0 8px 24px rgba(0,0,0,0.7);';
      autofillBtn.onclick = function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        if (creds.length === 1) {
          window.__hudFillCredentials(creds[0].username || '', creds[0].password || '');
        } else if (window.HudBridge && typeof window.HudBridge.openAutofillPicker === 'function') {
          window.HudBridge.openAutofillPicker(host);
        }
      };
      document.documentElement.appendChild(autofillBtn);
    } catch (e) {}
  }

  if (!isInternal) {
    document.addEventListener('submit', function(e) {
      captureLoginAttempt(e.target);
    }, true);

    document.addEventListener('click', function(e) {
      const btn = e.target && e.target.closest ? e.target.closest('button, input[type="submit"], [role="button"]') : null;
      if (btn) {
        setTimeout(function() { captureLoginAttempt(btn.form || document); }, 80);
      }
    }, true);

    setTimeout(checkAutofillPrompt, 700);
    setTimeout(checkAutofillPrompt, 2000);
  }

  // ---------------------------------------------------------------------------
  // 6. INTERACTIVE SELECTIVE ELEMENT BLOCKER (ELEMENT PICKER)
  // ---------------------------------------------------------------------------
  let pickerActive = false;
  let pickedEl = null;
  let pickerBox = null;
  let pickerBar = null;

  function buildCssSelector(el) {
    if (!el || el === document.body || el === document.documentElement) return '';
    if (el.id && /^[a-zA-Z][\w-]{1,50}$/.test(el.id)) {
      return '#' + CSS.escape(el.id);
    }
    const parts = [];
    let cur = el;
    let depth = 0;
    while (cur && cur.nodeType === 1 && cur !== document.body && cur !== document.documentElement && depth < 4) {
      let part = cur.tagName.toLowerCase();
      if (cur.id && /^[a-zA-Z][\w-]{1,50}$/.test(cur.id)) {
        parts.unshift('#' + CSS.escape(cur.id));
        break;
      }
      if (cur.classList && cur.classList.length > 0) {
        const cls = Array.from(cur.classList)
          .filter(c => c.length > 1 && c.length < 36 && !/^(active|open|show|visible|selected)$/i.test(c))
          .slice(0, 2);
        if (cls.length > 0) {
          part += '.' + cls.map(c => CSS.escape(c)).join('.');
        }
      }
      if (cur.parentElement) {
        const sameTag = Array.from(cur.parentElement.children).filter(ch => ch.tagName === cur.tagName);
        if (sameTag.length > 1) {
          const idx = sameTag.indexOf(cur) + 1;
          part += ':nth-of-type(' + idx + ')';
        }
      }
      parts.unshift(part);
      cur = cur.parentElement;
      depth++;
    }
    return parts.join(' > ');
  }

  function updatePickerHighlight() {
    if (!pickerBox) return;
    if (!pickedEl) {
      pickerBox.style.display = 'none';
      return;
    }
    const r = pickedEl.getBoundingClientRect();
    pickerBox.style.display = 'block';
    pickerBox.style.left = Math.max(0, r.left) + 'px';
    pickerBox.style.top = Math.max(0, r.top) + 'px';
    pickerBox.style.width = Math.max(4, r.width) + 'px';
    pickerBox.style.height = Math.max(4, r.height) + 'px';

    const info = document.getElementById('__hud_picker_info');
    if (info) {
      const sel = buildCssSelector(pickedEl);
      info.textContent = sel.length > 42 ? sel.slice(0, 42) + '...' : sel;
    }
  }

  function onPickerTap(e) {
    if (!pickerActive) return;
    if (pickerBar && pickerBar.contains(e.target)) return;
    e.preventDefault();
    e.stopPropagation();
    e.stopImmediatePropagation();
    if (e.target && e.target !== document.body && e.target !== document.documentElement) {
      pickedEl = e.target;
      updatePickerHighlight();
    }
  }

  window.__hudStopPicker = function() {
    pickerActive = false;
    pickedEl = null;
    document.removeEventListener('click', onPickerTap, true);
    if (pickerBox) { pickerBox.remove(); pickerBox = null; }
    if (pickerBar) { pickerBar.remove(); pickerBar = null; }
  };

  window.__hudStartPicker = function() {
    if (isInternal) return;
    if (pickerActive) { window.__hudStopPicker(); return; }
    pickerActive = true;
    pickedEl = null;

    pickerBox = document.createElement('div');
    pickerBox.id = '__hud_picker_box';
    pickerBox.style.cssText =
      'position:fixed;z-index:2147483646;pointer-events:none;display:none;' +
      'border:2px solid #ff4d2d;background:rgba(255,77,45,0.22);border-radius:4px;box-sizing:border-box;';
    document.documentElement.appendChild(pickerBox);

    pickerBar = document.createElement('div');
    pickerBar.id = '__hud_picker_bar';
    pickerBar.style.cssText =
      'position:fixed;top:8px;left:8px;right:8px;z-index:2147483647;' +
      'background:#0b1117;border:1px solid #34d399;border-radius:14px;padding:10px;' +
      'font-family:-apple-system,Roboto,sans-serif;color:#fff;box-shadow:0 10px 30px rgba(0,0,0,0.75);';

    pickerBar.innerHTML =
      '<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">' +
        '<span style="font-size:12px;font-weight:900;color:#34d399;">ELEMENT BLOCKER</span>' +
        '<span id="__hud_picker_info" style="font-size:10px;color:#8a99ad;font-family:monospace;">Dodirni element za sakrivanje</span>' +
      '</div>' +
      '<div style="display:grid;grid-template-columns:1fr 1.2fr 1fr 1fr;gap:6px;">' +
        '<button id="__hp_parent" style="height:32px;border-radius:999px;border:1px solid rgba(56,189,248,0.45);background:#121c24;color:#38bdf8;font-size:11px;font-weight:800;">Šire ↑</button>' +
        '<button id="__hp_block" style="height:32px;border-radius:999px;border:none;background:#ff4d2d;color:#fff;font-size:11px;font-weight:900;">Blokiraj</button>' +
        '<button id="__hp_undo" style="height:32px;border-radius:999px;border:1px solid rgba(255,255,255,0.2);background:#121c24;color:#cbd5e1;font-size:11px;font-weight:800;">Undo</button>' +
        '<button id="__hp_done" style="height:32px;border-radius:999px;border:none;background:#34d399;color:#04130d;font-size:11px;font-weight:900;">Gotovo</button>' +
      '</div>';

    document.documentElement.appendChild(pickerBar);

    document.getElementById('__hp_parent').onclick = function(ev) {
      ev.stopPropagation();
      if (pickedEl && pickedEl.parentElement && pickedEl.parentElement !== document.body && pickedEl.parentElement !== document.documentElement) {
        pickedEl = pickedEl.parentElement;
        updatePickerHighlight();
      }
    };

    document.getElementById('__hp_block').onclick = function(ev) {
      ev.stopPropagation();
      if (!pickedEl) return;
      const sel = buildCssSelector(pickedEl);
      if (!sel) return;
      pickedEl.style.setProperty('display', 'none', 'important');
      if (window.HudBridge && typeof window.HudBridge.addBlockedSelector === 'function') {
        try {
          const updated = JSON.parse(window.HudBridge.addBlockedSelector(host, sel));
          applyBlockedSelectors(updated);
        } catch (err) {}
      }
      pickedEl = null;
      updatePickerHighlight();
    };

    document.getElementById('__hp_undo').onclick = function(ev) {
      ev.stopPropagation();
      if (window.HudBridge && typeof window.HudBridge.undoBlockedSelector === 'function') {
        try {
          const updated = JSON.parse(window.HudBridge.undoBlockedSelector(host));
          applyBlockedSelectors(updated);
        } catch (err) {}
      }
    };

    document.getElementById('__hp_done').onclick = function(ev) {
      ev.stopPropagation();
      window.__hudStopPicker();
    };

    document.addEventListener('click', onPickerTap, true);
  };

  // ---------------------------------------------------------------------------
  // 7. POP-UP SELECTION TRANSLATOR (CORS-free via Native Android Bridge)
  // ---------------------------------------------------------------------------
  let transBtn = null;
  let transCard = null;
  let selTimer = null;
  let activeReqId = 0;

  function removeTransUi() {
    if (transBtn) { transBtn.remove(); transBtn = null; }
    if (transCard) { transCard.remove(); transCard = null; }
  }

  window.__hudOnTranslation = function(reqId, resultText) {
    if (Number(reqId) !== activeReqId) return;
    if (transBtn) { transBtn.remove(); transBtn = null; }
    if (!transCard) {
      transCard = document.createElement('div');
      transCard.id = '__hud_trans_card';
      transCard.style.cssText =
        'position:fixed;left:12px;right:12px;bottom:14px;z-index:2147483647;' +
        'background:#0b1117;border:1px solid #34d399;border-radius:16px;padding:12px 14px;' +
        'color:#fff;font-family:-apple-system,Roboto,sans-serif;box-shadow:0 12px 32px rgba(0,0,0,0.8);';
      document.documentElement.appendChild(transCard);
    }
    transCard.innerHTML =
      '<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">' +
        '<span style="font-size:11px;font-weight:900;color:#34d399;letter-spacing:0.08em;">GOOGLE PRIJEVOD</span>' +
        '<div style="display:flex;gap:8px;">' +
          '<button id="__ht_copy" style="border:1px solid rgba(56,189,248,0.4);background:#121c24;color:#38bdf8;border-radius:999px;padding:3px 10px;font-size:11px;font-weight:800;">Kopiraj</button>' +
          '<button id="__ht_close" style="border:none;background:#1e293b;color:#fff;border-radius:999px;width:24px;height:24px;font-size:13px;font-weight:900;">×</button>' +
        '</div>' +
      '</div>' +
      '<div id="__ht_body" style="font-size:14px;line-height:1.45;color:#f1f5f9;max-height:38vh;overflow-y:auto;"></div>';
    document.getElementById('__ht_body').textContent = resultText || 'Prijevod nije dostupan.';
    document.getElementById('__ht_close').onclick = removeTransUi;
    document.getElementById('__ht_copy').onclick = function() {
      try { navigator.clipboard.writeText(resultText || ''); } catch (e) {}
      if (window.HudBridge && typeof window.HudBridge.showToast === 'function') {
        window.HudBridge.showToast('Prijevod kopiran');
      }
    };
  };

  if (!isInternal) {
    document.addEventListener('selectionchange', function() {
      if (pickerActive) return;
      clearTimeout(selTimer);
      selTimer = setTimeout(function() {
        const sel = window.getSelection ? window.getSelection().toString().trim() : '';
        if (sel.length < 2 || sel.length > 900) {
          if (transBtn) { transBtn.remove(); transBtn = null; }
          return;
        }
        if (!transBtn) {
          transBtn = document.createElement('button');
          transBtn.id = '__hud_trans_btn';
          transBtn.type = 'button';
          transBtn.textContent = '🌐 Prevedi označeno';
          transBtn.style.cssText =
            'position:fixed;right:14px;bottom:14px;z-index:2147483647;' +
            'height:36px;padding:0 14px;border-radius:999px;border:1px solid #34d399;' +
            'background:#0b1117;color:#34d399;font-family:-apple-system,Roboto,sans-serif;' +
            'font-size:12px;font-weight:900;box-shadow:0 8px 24px rgba(0,0,0,0.7);';
          document.documentElement.appendChild(transBtn);
        }
        transBtn.onclick = function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          const currentSel = window.getSelection ? window.getSelection().toString().trim() : sel;
          if (!currentSel) return;
          activeReqId = Date.now();
          transBtn.textContent = 'Prevodim...';
          if (window.HudBridge && typeof window.HudBridge.translateSelection === 'function') {
            window.HudBridge.translateSelection(currentSel, String(activeReqId));
          }
        };
      }, 360);
    });
  }

  // ---------------------------------------------------------------------------
  // 8. READER MODE
  // ---------------------------------------------------------------------------
  let readerFontSize = 18;
  window.__hudToggleReader = function() {
    const existing = document.getElementById('__hud_reader_overlay');
    if (existing) {
      existing.remove();
      return false;
    }
    const candidates = Array.from(document.querySelectorAll('article, main, [role="main"], .post-content, .article-content, .entry-content, body'));
    let best = document.body;
    let bestScore = 0;
    candidates.forEach(node => {
      const ps = node.querySelectorAll('p');
      let score = 0;
      ps.forEach(p => { score += (p.innerText || '').trim().length; });
      if (score > bestScore && node !== document.body) {
        bestScore = score;
        best = node;
      }
    });

    const title = (document.querySelector('h1') ? document.querySelector('h1').innerText : document.title) || '';
    const blocks = [];
    best.querySelectorAll('h2, h3, p, blockquote, li').forEach(el => {
      const txt = (el.innerText || '').trim();
      if (txt.length < 25 && el.tagName === 'P') return;
      if (txt.length === 0) return;
      blocks.push({ tag: el.tagName.toLowerCase(), text: txt });
    });

    const overlay = document.createElement('div');
    overlay.id = '__hud_reader_overlay';
    overlay.style.cssText =
      'position:fixed;inset:0;z-index:2147483645;background:#070a0f;color:#e2e8f0;' +
      'overflow-y:auto;padding:16px 18px 80px;font-family:Georgia,serif;';

    const bar = document.createElement('div');
    bar.style.cssText =
      'position:sticky;top:0;display:flex;justify-content:space-between;align-items:center;' +
      'background:rgba(11,17,23,0.95);border:1px solid rgba(52,211,153,0.35);border-radius:999px;' +
      'padding:6px 10px;margin-bottom:18px;font-family:-apple-system,Roboto,sans-serif;';
    bar.innerHTML =
      '<span style="font-size:11px;font-weight:900;color:#34d399;padding-left:6px;">READER MODE</span>' +
      '<div style="display:flex;gap:6px;">' +
        '<button id="__hr_dec" style="border:1px solid #334155;background:#121c24;color:#fff;border-radius:999px;padding:4px 10px;font-size:12px;font-weight:800;">A-</button>' +
        '<button id="__hr_inc" style="border:1px solid #334155;background:#121c24;color:#fff;border-radius:999px;padding:4px 10px;font-size:12px;font-weight:800;">A+</button>' +
        '<button id="__hr_exit" style="border:none;background:#34d399;color:#04130d;border-radius:999px;padding:4px 12px;font-size:12px;font-weight:900;">Zatvori</button>' +
      '</div>';

    const content = document.createElement('div');
    content.id = '__hr_content';
    content.style.cssText = 'max-width:680px;margin:0 auto;font-size:' + readerFontSize + 'px;line-height:1.72;';

    const h1 = document.createElement('h1');
    h1.textContent = title;
    h1.style.cssText = 'font-family:-apple-system,Roboto,sans-serif;font-size:1.45em;line-height:1.25;color:#fff;margin-bottom:16px;';
    content.appendChild(h1);

    if (blocks.length === 0) {
      const p = document.createElement('p');
      p.textContent = (document.body.innerText || '').slice(0, 12000);
      content.appendChild(p);
    } else {
      blocks.forEach(b => {
        const node = document.createElement(b.tag === 'li' ? 'p' : b.tag);
        node.textContent = (b.tag === 'li' ? '• ' : '') + b.text;
        node.style.marginBottom = '14px';
        if (b.tag === 'h2' || b.tag === 'h3') {
          node.style.color = '#34d399';
          node.style.fontFamily = '-apple-system,Roboto,sans-serif';
          node.style.marginTop = '20px';
        }
        if (b.tag === 'blockquote') {
          node.style.borderLeft = '3px solid #38bdf8';
          node.style.paddingLeft = '12px';
          node.style.color = '#94a3b8';
        }
        content.appendChild(node);
      });
    }

    overlay.appendChild(bar);
    overlay.appendChild(content);
    document.documentElement.appendChild(overlay);

    document.getElementById('__hr_dec').onclick = function() {
      readerFontSize = Math.max(13, readerFontSize - 2);
      content.style.fontSize = readerFontSize + 'px';
    };
    document.getElementById('__hr_inc').onclick = function() {
      readerFontSize = Math.min(28, readerFontSize + 2);
      content.style.fontSize = readerFontSize + 'px';
    };
    document.getElementById('__hr_exit').onclick = function() {
      overlay.remove();
    };
    return true;
  };
})();

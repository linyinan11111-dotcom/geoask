/* The native bridge is available only to this packaged, isolated document. */
(() => {
  'use strict';
  document.documentElement.classList.add('android-app');
  const pending = new Map();
  let serial = 0;
  window.__geoaskReply = (id, response) => {
    const entry = pending.get(id);
    if (!entry) return;
    clearTimeout(entry.timer); pending.delete(id);
    entry.resolve(new Response(JSON.stringify(response.body), {
      status: response.status, headers: {'Content-Type': 'application/json'}
    }));
  };
  window.__geoaskExport = message => {
    const status = document.querySelector('#status-text');
    if (status) status.textContent = message;
    const toast = document.querySelector('#toast');
    if (!toast) return;
    toast.textContent = message;
    toast.hidden = false;
    clearTimeout(toast._geoaskTimer);
    toast._geoaskTimer = setTimeout(() => { toast.hidden = true; }, 4000);
  };
  const originalFetch = window.fetch.bind(window);
  window.fetch = (input, options = {}) => {
    const url = new URL(typeof input === 'string' ? input : input.url, location.href);
    if (url.origin !== location.origin || !url.pathname.startsWith('/api/')) return originalFetch(input, options);
    return new Promise((resolve, reject) => {
      const id = String(++serial);
      const timer = setTimeout(() => { pending.delete(id); reject(new Error('操作超时，请重试。')); }, 180000);
      pending.set(id, {resolve, reject, timer});
      window.GeoaskNative.request(id, url.pathname.slice(5) + url.search, options.body || '{}');
    });
  };
  const setText = (selector, text) => {
    const node = document.querySelector(selector);
    if (node) node.textContent = text;
  };
  addEventListener('DOMContentLoaded', () => {
    setText('.map-footer > span:first-child', '长按地图设置起点 · 双指缩放');
    const map = document.querySelector('#map');
    if (map) map.setAttribute('aria-label', '交互地图，拖动移动，长按设置起点，双指缩放');
    const url = document.querySelector('#llm-url');
    if (url) url.placeholder = 'https://api.deepseek.com';
    setText('#llm-key-status', '密钥仅在手机本机使用');
    const form = document.querySelector('#origin-form');
    const grid = form?.querySelector('.field-grid');
    const submit = form?.querySelector('button[type="submit"]');
    if (form && grid && submit) {
      setText('#origin-dialog .modal-description', '先用当前位置，或长按地图选点。经纬度是可选项。');
      const quick = document.createElement('div');
      quick.className = 'origin-quick';
      const here = document.createElement('button');
      here.type = 'button';
      here.className = 'primary full-width';
      here.textContent = '使用当前位置';
      here.addEventListener('click', () => {
        document.querySelector('#origin-dialog')?.close();
        document.querySelector('#locate')?.click();
      });
      const hold = document.createElement('p');
      hold.className = 'origin-hold';
      hold.textContent = '也可以长按地图设置起点。';
      const details = document.createElement('details');
      details.className = 'origin-advanced';
      const summary = document.createElement('summary');
      summary.textContent = '手动输入经纬度';
      details.append(summary, grid, submit);
      quick.append(here, hold);
      const description = form.querySelector('.modal-description');
      description?.insertAdjacentElement('afterend', quick);
      form.append(details);
    }
    // Some phone keyboards do not shrink the WebView. Bring the focused field back into view.
    document.addEventListener('focusin', event => {
      const field = event.target;
      if (!(field instanceof HTMLElement) || !field.matches('input, textarea, select')) return;
      const reveal = () => {
        const box = field.getBoundingClientRect();
        const view = window.visualViewport;
        const top = view ? view.offsetTop : 0;
        const bottom = view ? view.offsetTop + view.height : window.innerHeight;
        if (box.bottom > bottom - 12 || box.top < top + 8) field.scrollIntoView({block: 'center', inline: 'nearest'});
      };
      setTimeout(reveal, 60);
      setTimeout(reveal, 320);
    });
  });
})();

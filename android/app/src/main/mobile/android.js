/* The native bridge is available only to this packaged, isolated document. */
(() => {
  'use strict';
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
    document.documentElement.classList.add('android-app');
    setText('.map-footer > span:first-child', '长按地图设置起点 · 双击放大');
    setText('#origin-dialog .modal-description', '输入 WGS84 经纬度，也可以长按地图选择起点。');
    const map = document.querySelector('#map');
    if (map) map.setAttribute('aria-label', '交互地图，拖动移动，长按设置起点，双击缩放');
    const url = document.querySelector('#llm-url');
    if (url) url.placeholder = 'https://api.deepseek.com';
    setText('#llm-key-status', '密钥仅在手机本机使用');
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

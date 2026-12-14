// Read account identity without concatenating adjacent display-name/email nodes.
// Shared by the visible Flow browser and the background account synchronizer.
(function () {
  const pattern = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
  function email(text) {
    const match = String(text || '').match(pattern);
    return match && !/example\.com|support\.google|noreply|no-reply/i.test(match[0]) ? match[0] : '';
  }
  function visible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    for (let p = el; p && p.nodeType === 1; p = p.parentElement) {
      const style = getComputedStyle(p);
      if (p.hidden || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
    }
    const rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  }
  function elements(root, selector) {
    return (root.matches && root.matches(selector) ? [root] : []).concat(Array.from(root.querySelectorAll(selector)));
  }
  function read(root = document) {
    // Prefer explicit email fields even if a .user-details parent occurs first.
    for (const el of elements(root, '[data-email], [data-email-address], .user-email, [class*="user-email"], a[href^="mailto:"]')) {
      if (!visible(el)) continue;
      for (const attr of ['data-email', 'data-email-address', 'href']) {
        const found = email(el.getAttribute(attr));
        if (found) return found;
      }
      const found = readTextNodes(el, true);
      if (found) return found;
    }
    // Walk individual text nodes. parent.textContent would join e.g.
    // <span>Jane Smith</span><span>jane@gmail.com</span> into Smithjane@gmail.com.
    for (const panel of elements(root, '.user-details, [aria-label="Account settings"], .flow-account-panel, [class*="account-panel"]')) {
      const text = readTextNodes(panel);
      if (text) return text;
    }
    for (const el of elements(root, '[aria-label], [title], img[alt]')) {
      if (!visible(el)) continue;
      for (const attr of ['aria-label', 'title', 'alt']) {
        const found = email(el.getAttribute(attr));
        if (found) return found;
      }
    }
    return readTextNodes(root);
  }
  function readTextNodes(root, emailField = false) {
    const fragments = [];
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      const parent = node.parentElement;
      if (!visible(parent) || parent.closest('script, style, noscript, .user-name, [class*="user-name"]')) continue;
      if (emailField) fragments.push(node.nodeValue);
      else {
        const found = email(node.nodeValue);
        if (found) return found;
      }
    }
    // Joining is safe only inside a dedicated email field, never a mixed panel.
    return emailField ? email(fragments.join('')) : '';
  }
  window.FlowgenAccountEmail = { read };
})();

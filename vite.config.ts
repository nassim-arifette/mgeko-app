import { defineConfig, type ProxyOptions } from 'vite';

const UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';
const SITE = 'https://www.mgeko.cc';

function proxy(target: string, prefix: string): ProxyOptions {
  return {
    target,
    changeOrigin: true,
    cookieDomainRewrite: '',
    rewrite: (p) => p.slice(prefix.length) || '/',
    headers: { 'User-Agent': UA },
    configure(p) {
      p.on('proxyReq', (req) => {
        if (req.getHeader('origin')) req.setHeader('origin', target);
        req.setHeader('referer', target + '/');
      });
      p.on('proxyRes', (res) => {
        const loc = res.headers.location;
        if (loc) res.headers.location = loc.startsWith(SITE) ? prefix + loc.slice(SITE.length) : loc.startsWith('/') ? prefix + loc : loc;
        const cookies = res.headers['set-cookie'];
        if (cookies) res.headers['set-cookie'] = cookies.map((c) => c.replace(/;\s*secure/gi, '').replace(/;\s*samesite=none/gi, '; SameSite=Lax'));
      });
    },
  };
}

// In the browser (dev only) every site request goes through this proxy; the Android build talks to the site directly.
export default defineConfig({
  base: './',
  define: { __APP_VERSION__: JSON.stringify(process.env.npm_package_version ?? '1.0.0') },
  server: {
    host: true,
    proxy: {
      '/mg': proxy(SITE, '/mg'),
      '/img5': proxy('https://imgsrv5.com', '/img5'),
      '/imgcdn': proxy('https://images.mgeko.cc', '/imgcdn'),
    },
  },
});

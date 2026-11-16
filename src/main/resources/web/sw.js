// Only top-level navigation gets an offline landing page. Account data and writes always use the network.
self.addEventListener('fetch', event => {
  if (event.request.mode !== 'navigate' || event.request.method !== 'GET') return;
  event.respondWith(fetch(event.request).catch(() => new Response(
    '<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Campus Club · Offline</title><main><h1>Campus Club is offline</h1><p>Reconnect to the campus server to see current activities and bookings.</p><a href="/">Try again</a></main></html>',
    {status:503, headers:{'Content-Type':'text/html; charset=utf-8','Cache-Control':'no-store'}}
  )));
});

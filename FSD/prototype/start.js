function fresh() { const s = seed(), keep = S; S = s; s.shop = 'A'; const j = job('301'); issue(j, j.at, 'Ramesh'); s.shop = null; if (keep) s.lang = keep.lang; return s; }
function setPath(p, v) { const k = p.split('.'), last = k.pop(); let o = S; for (const x of k) o = o[x]; o[last] = v; }

/* What to try. Each one signs in as the right person and opens the right page. */
const as = (id, shop = 'A') => { S.phone = S.auth = null; S.me = id; S.shop = shop; S.sheet = null; S.form = {}; S.q = ''; S.flt = {}; };
const put = h => { history.pushState(null, '', '#' + h); render(); };
const TRY = [
  ['Sign in as the shop owner', 'Use the sample mobile number and OTP, then set a PIN. Afterwards choose More, then Lock the app, to open it with the PIN.', () => { A.signout(); render(); $('#auth-mob').focus(); }],
  ['Book an order when the rate is missing', 'The 18K rate is not entered today, so booking stops until you enter it.', () => { as('u2'); const j = job('1003'); put(j ? 'order-1003' : 'orders'); if (j?.st === 'DRAFT') A.book('1003'); }],
  ['Bill a chain that came out heavier', 'It is 0.400 g over the estimate and today’s rate is higher. The bill still uses the booking rate, and the balance is ₹55,534.00.', () => { as('u1'); const j = job('1001'); put('item-1001-1'); if (j.items[0].st === 'QUALITY_CHECK') A.complete('1001:1', { gross: '10.900', stone: '0.500' }); }],
  ['Make a new order with several items', 'Try a 1.000 g ring. Its making charge rises to the ₹800 minimum.', () => { as('u1'); put('home'); A.newOrder(); }],
  ['Sell a ready-made item, part paid in old gold', 'Issue the bill, tap Old gold, then take the rest in cash or UPI.', () => { as('u2'); put('home'); A.newSale(); }],
  ['Receive a repair', 'One screen for the customer, photo, weight, problem and price. If the customer agrees to the price, work starts at once.', () => { as('u2'); put('home'); A.newRepair(); }],
  ['Weigh and deliver a finished repair', 'Enter the final weight, then take payment, bill and hand over on one screen. Try a different weight to see the reason box.', () => { as('u2'); put('repair-503'); }],
  ['Handle a repair the customer may refuse', 'The price was entered later. Record that the customer agrees, or refuses and takes the item back.', () => { as('u2'); put('repair-501'); }],
  ['See the goldsmith’s side', 'Only assigned work, with no prices or customer details.', () => { as('u3'); put('jobs'); }],
  ['Take back a sold ring and refund it', 'On the ₹1,00,000 invoice, issue a credit note for the ₹10,000 ring. Then pay the refund.', () => { as('u1'); const v = D().inv.find(v => v.job === '301' && !v.cancelled); put(v ? 'doc-inv-' + v.id : 'sale-301'); }],
  ['See the printed bill', 'It follows your sample, with GST, terms and a UPI QR code. Tap the bill to enlarge it. Change shop details in More, Shop settings.', () => { as('u1'); const v = D().inv.find(v => v.job === '301'); put(v ? 'doc-inv-' + v.id : 'sale-301'); }],
  ['Open a shop whose plan has ended', 'Open work can be finished, but new work is stopped.', () => { as('u5', 'B'); put('home'); }],
  ['Create or renew a shop', 'The platform admin sees shops and plans, never their business data. A new shop’s owner can sign in with the mobile number you enter.', () => { as('u0', null); put('shops'); }]];
function drawGuide() {
  $('#guide').innerHTML = `<div class="in"><button class="b s shut" data-a="guide">Back to the app</button><h1>Try the jewellery shop app</h1><p>This is a working demo of SRS version 2.4. Tap one to open it in the app.</p><ol>${TRY.map((x, i) => `<li><button data-a="try" data-x="${i}"><b>${x[0]}</b><span>${x[1]}</span></button></li>`).join('')}</ol><p class="dim">To repeat one from the beginning, choose More, then Start the demo again.</p><h2>Four rules to confirm while you try it</h2><ul><li>Booking locks the rate even with no advance.</li><li>If an order is cancelled, the owner decides how much of the advance to return.</li><li>Old gold is filled in at today’s selling rate, and can be changed.</li><li>Customers cannot bring their own gold to be made into a new item.</li></ul><p class="dim">All people, rates, prices, tax rates and limits are samples. What you enter stays in this browser only. It is not a real shop system.</p></div>`;
}
A.try = i => { $('#toast').classList.remove('on'); document.body.classList.remove('g'); TRY[i][2](); };

document.addEventListener('click', ev => { const b = ev.target.closest('[data-a],[data-go]'); if (ev.target.id === 'sheet') return A.close(); if (!b) return; b.dataset.go ? go(b.dataset.go) : A[b.dataset.a](b.dataset.x); });
const lives = () => document.querySelectorAll('[data-live]').forEach(x => x.innerHTML = LIVE[x.dataset.live]()), shows = () => document.querySelectorAll('[data-show]').forEach(x => x.hidden = !SHOW[x.dataset.show]());
document.addEventListener('input', ev => { const x = ev.target, m = x.dataset.m; if (!m) return; setPath(m, x.type === 'checkbox' ? x.checked : x.value); if (m === 'sheet.f.carat' && S.sheet.k === 'og') { const r = rateNow(x.value); S.sheet.f.rate = r ? plain(r) : ''; $('#sheet-f-rate').value = S.sheet.f.rate; } if ($('#err')) $('#err').innerHTML = ''; lives(); shows(); save(); });
document.addEventListener('change', ev => { const x = ev.target, m = x.dataset.photo, f = m && x.files[0]; if (!f) return; const u = URL.createObjectURL(f), im = new Image(); im.onload = () => { const k = Math.min(1, 480 / Math.max(im.width, im.height)), c = document.createElement('canvas'); c.width = im.width * k; c.height = im.height * k; c.getContext('2d').drawImage(im, 0, 0, c.width, c.height); setPath(m, c.toDataURL('image/jpeg', .7)); URL.revokeObjectURL(u); render(); }; im.onerror = () => toast('This photo could not be opened.'); im.src = u; });
document.addEventListener('keydown', ev => { if (ev.key === 'Escape' && S.sheet) A.close(); if (ev.key === 'Enter' && ev.target.matches('.auth input')) A.authGo(); if (ev.key === 'Enter' && ev.target.matches('#sheet input:not([type=checkbox]):not([type=file])') && $('.ft .b')) A.sheetGo(); });
addEventListener('hashchange', () => { S.sheet = null; render(); });
addEventListener('popstate', () => { S.sheet = null; render(); });
// Demo data saved while repairs still had eight steps.
function upgradeRepairs(s) {
  const to = { INSPECTION: 'RECEIVED', ESTIMATE_PENDING: 'RECEIVED', APPROVED: 'IN_PROGRESS', QUALITY_CHECK: 'READY', REJECTED: 'CANCELLED' };
  for (const d of Object.values(s.shops)) d.jobs.filter(j => j.type === 'repair').forEach(j => { j.st = to[j.st] || j.st; if (['IN_PROGRESS', 'READY', 'DELIVERED'].includes(j.st)) j.ok ||= { at: j.log.find(l => /Approved$/.test(l.txt))?.at || j.at, by: '' }; });
  s.sheet = null; if (s.flt) s.flt.repair = 'open'; if (s.form?.rep) s.form = {}; s.rep4 = 1;
}
// Demo data saved in a browser before GST numbers were added.
function upgrade(s) {
  if (!s.rep4) upgradeRepairs(s);
  // Saved before people had mobile numbers.
  const mobs = Object.fromEntries(seed().users.map(u => [u.id, u.mob])); s.users.forEach((u, i) => u.mob ||= mobs[u.id] || '55501900' + String(i).padStart(2, '0'));
  for (const d of Object.values(s.shops)) {
    if (d.terms === undefined) { Object.assign(d, { email: '', pan: '', upi: '', terms: TERMS }, d.id === 'A' && SAMPLE_BILL); d.set.dueDays = '0'; if (d.id === 'A') d.inv.forEach(v => Object.assign(v.shop, SAMPLE_BILL)); }
    if (d.gst !== undefined) continue; d.gst = d.id === 'A' ? SAMPLE_GST : ''; d.set.sac = SAC; d.set.prefix = d.set.prefix.slice(0, 4); d.set.cats.forEach(c => c.hsn ||= HSN); if (d.gst) d.inv.forEach(v => { v.shop.gst = d.gst; v.lines.forEach(l => l.c ? l.hsn = HSN : l.sac = SAC); }); }
  return s;
}
function start(d) { let s = d?.v ? d : null; if (!s) try { s = JSON.parse(localStorage.getItem('jewel-demo-1')); } catch { } S = s?.v === 1 ? upgrade(s) : fresh(); if (!d?.v && S.phone && S.me) S.me = S.sheet = S.auth = null; /* Opening the app again asks for the PIN. */ render(); }
window.claude?.hot?.snapshot(() => S);
window.claude?.hot?.ready ? window.claude.hot.ready(start) : start(window.claude?.hot?.data);

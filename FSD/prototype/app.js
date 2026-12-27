/* State, lookups and business rules. Screens are in screens.js, button actions in actions.js. */
let S;
const $ = q => document.querySelector(q);
const e = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const t = s => (S.lang === 'kn' && KN[s]) || s;
const today = () => ymd(Date.now());
const inr = p => (p < 0 ? '−' : '') + '₹' + (Math.abs(p) / 100).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const inr0 = p => (p < 0 ? '−' : '') + '₹' + Math.round(Math.abs(p) / 100).toLocaleString('en-IN');
const gm = m => (m / 1000).toFixed(3) + ' g';
const plain = p => (p / 100).toFixed(2);
const dt = x => { const d = typeof x === 'string' ? new Date(x + 'T00:00') : new Date(x); return isNaN(d) ? '' : d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: d.getFullYear() === new Date().getFullYear() ? undefined : 'numeric' }); };
const tm = x => dt(x) + ', ' + new Date(x).toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' });

const D = () => S.shops[S.shop];
const me = () => S.users.find(u => u.id === S.me);
const role = () => me()?.role;
const isOwner = () => role() === 'owner';
const user = id => S.users.find(u => u.id === id);
const smiths = () => S.users.filter(u => u.role === 'goldsmith' && u.on && u.shops.includes(S.shop));
const cust = id => D().cust.find(c => c.id === id);
const job = id => D().jobs.find(j => j.id === String(id));
const canRates = () => isOwner() || (role() === 'staff' && D().set.staffRates);
const canReports = () => isOwner() || (role() === 'staff' && D().set.staffReports);
const expired = (d = D()) => d.exp < today();
const rateNow = c => D().rates.filter(r => r.carat === c && ymd(r.at) === today()).at(-1)?.rate ?? null;

const dmy = x => ymd(x).split('-').reverse().join('-');
const panOf = s => s.pan || (s.gst || '').slice(2, 12);

const TYPE = { order: 'Order', repair: 'Repair', sale: 'Sale' };
const no = j => ({ order: 'ORD-', repair: 'REP-', sale: 'SAL-' })[j.type] + j.id;
const ST = { DRAFT: ['Draft', 'warn'], BOOKED: ['Booked', ''], IN_PROGRESS: ['In progress', ''], READY: ['Ready', 'ok'], DELIVERED: ['Delivered', 'ok'], CANCELLED: ['Cancelled', 'bad'], PENDING: ['Pending', 'warn'], QUALITY_CHECK: ['Quality check', 'warn'], RECEIVED: ['Received', ''], RETURNED: ['Returned', ''], ISSUED: ['Issued', ''] };
/* Repairs go through four steps. A repair waits at Received only until the customer agrees to the price. */
const RSTEP = [['RECEIVED', 'Received'], ['IN_PROGRESS', 'In repair'], ['READY', 'Ready'], ['DELIVERED', 'Delivered']];
const stName = j => j.type === 'repair' && j.st === 'IN_PROGRESS' ? 'In repair' : ST[j.st][0];
const needs = j => j.type !== 'repair' ? '' : j.st === 'RECEIVED' ? (j.est ? 'Waiting for customer' : 'Enter price') : j.st === 'READY' && !j.fin ? 'Enter final weight' : j.st === 'CANCELLED' ? 'Return item' : '';
const chipJ = j => `<span class="st ${ST[j.st][1]}">${t(stName(j))}</span>${needs(j) ? ` <span class="st warn">${t(needs(j))}</span>` : ''}`;
const chip = s => `<span class="st ${ST[s][1]}">${t(ST[s][0])}</span>`;
const live = j => (j.items || []).filter(i => i.st !== 'CANCELLED');

/* Prices. A booked item always uses its own locked rate. */
const formOf = it => ({ ...it.f, ...(it.act || {}) });
// A shop without a GST number cannot charge GST, so its prices carry no tax.
const gstForm = f => D().gst ? f : { ...f, tax: '0' };
const price = (f, rate) => Core.price(gstForm(f), rate);
const repairPrice = (f, rate) => Core.repair(gstForm(f), rate);
const stateOf = g => STATES[g.slice(0, 2)] + ' (' + g.slice(0, 2) + ')';
const calcItem = it => price(formOf(it), it.rate ?? rateNow(it.f.carat) ?? 0);
const calcRepair = j => repairPrice({ ...j.est, weight: j.f.weight }, j.rate ?? rateNow(j.f.carat) ?? 0);
const activeInv = j => D().inv.find(v => v.job === j.id && !v.cancelled);
const ended = j => ['CANCELLED', 'RETURNED'].includes(j.st);
function amounts(j) {
  let raw = 0, tax = 0, sub = 0; const pct = new Set();
  if (ended(j)) { raw = sub = j.kept || 0; if (j.type === 'repair' && D().gst) { ({ sub, tax } = Core.inclusive(raw, D().set.repTax)); pct.add(D().set.repTax); } }
  else if (j.type === 'repair') { if (j.est) { const c = calcRepair(j); raw = c.total; tax = c.tax; sub = c.sub; pct.add(c.pct); } }
  else live(j).forEach(i => { const c = calcItem(i); raw += c.total; tax += c.tax; sub += c.sub; pct.add(c.pct); });
  const total = Core.round(raw);
  return { sub, tax, pct: pct.size === 1 ? [...pct][0] : '', raw, total, ro: total - raw };
}
const total = j => activeInv(j)?.total ?? amounts(j).total;
const paysOf = j => D().pays.filter(p => p.job === j.id);
const net = j => paysOf(j).reduce((a, p) => a + (p.kind === 'pay' ? p.amt : -p.amt), 0);
const credits = j => { const v = activeInv(j); return v ? D().cn.filter(c => c.inv === v.id).reduce((a, c) => a + c.amt, 0) : 0; };
const bal = j => total(j) - credits(j) - net(j);
const noRate = j => j.type !== 'repair' && !ended(j) && live(j).some(i => !i.rate && !rateNow(i.f.carat));

function overdue() {
  const out = [];
  D().jobs.forEach(j => {
    if (j.type === 'order' && ['BOOKED', 'IN_PROGRESS'].includes(j.st)) live(j).forEach(i => i.st !== 'READY' && i.f.due && i.f.due < today() && out.push({ j, i, due: i.f.due }));
    if (j.type === 'repair' && ['RECEIVED', 'IN_PROGRESS'].includes(j.st) && j.f.due && j.f.due < today()) out.push({ j, due: j.f.due });
  });
  return out;
}
const isOpen = j => !['DRAFT', 'DELIVERED', 'RETURNED'].includes(j.st) && !(j.st === 'CANCELLED' && j.type === 'order');

/* Records */
const seq = k => ++D().seq[k];
const log = (o, txt, note = '', photo = '') => (o.log ||= []).push({ at: Date.now(), by: me().name, txt, note, photo });
function sync(j) {
  if (j.type !== 'order' || ['DRAFT', 'DELIVERED'].includes(j.st)) return;
  const a = live(j), was = j.st;
  j.st = !a.length ? 'CANCELLED' : a.every(i => i.st === 'READY') ? 'READY' : a.some(i => i.st !== 'PENDING') ? 'IN_PROGRESS' : 'BOOKED';
  if (was !== j.st) log(j, `${ST[was][0]} → ${ST[j.st][0]}`);
}
function fy() { const d = new Date(), y = d.getFullYear() - (d.getMonth() < 3 ? 1 : 0); return String(y).slice(2) + '-' + String(y + 1).slice(2); }
function issue(j, at = Date.now(), by = me()?.name) {
  const d = D(), c = cust(j.cust), a = amounts(j);
  const hsnOf = n => d.set.cats.find(k => k.n === n)?.hsn || HSN;
  const v = { id: 'i' + seq('inv'), no: `${d.set.prefix}/${fy()}/${String(d.seq.inv).padStart(4, '0')}`, job: j.id, at, due: at + (parseInt(d.set.dueDays) || 0) * DAY, by, shop: { name: d.name, addr: d.addr, phone: d.phone, gst: d.gst, email: d.email, pan: panOf(d), upi: d.upi, terms: d.terms }, cust: { name: c.name, mob: c.mob, addr: c.addr, pan: c.pan, gst: c.gst, email: c.email, ship: c.ship }, ...a, lines: [] };
  if (ended(j)) v.lines.push({ title: 'Agreed inspection charge', flat: a.sub, tax: a.tax, pct: a.pct, sac: d.set.sac });
  else if (j.type === 'repair') v.lines.push({ title: j.f.desc, rep: calcRepair(j), gold: Core.wt(j.est.addGold), rate: j.rate ?? rateNow(j.f.carat), carat: j.f.carat, sac: d.set.sac });
  else live(j).forEach(i => v.lines.push({ title: i.f.desc || i.f.cat, f: { ...formOf(i), photo: '' }, c: calcItem(i), hsn: hsnOf(i.f.cat) }));
  d.inv.push(v); return v;
}
function addPay(j, p) { const n = seq('pay'); const r = { id: 'p' + n, no: 'RCP-' + n, job: j.id, kind: 'pay', ref: '', at: Date.now(), by: me().name, ...p }; D().pays.push(r); return r; }

/* Navigation uses the address hash, so the phone's Back button works. */
const route = () => { const h = location.hash.slice(1).split('-'); return { v: h[0], a: h[1], b: h[2], full: h.join('-') }; };
function go(h) { S.sheet = null; if (location.hash.slice(1) === h) render(); else location.hash = h; }
function toast(m) { const x = $('#toast'); x.textContent = m; x.classList.add('on'); clearTimeout(toast.t); toast.t = setTimeout(() => x.classList.remove('on'), 3200); }
function save() { try { localStorage.setItem('jewel-demo-1', JSON.stringify(S)); } catch { } }

/* Small pieces of markup */
const IC = { home: 'M3 11l9-8 9 8v9a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z', order: 'M7 3h10v18l-3-2-2 2-2-2-3 2zM10 8h4M10 12h4', plus: 'M12 5v14M5 12h14', tool: 'M14.5 6.5a4 4 0 0 1 5-3l-2.5 2.5.5 1.5 1.5.5L21.5 5.5a4 4 0 0 1-5.5 5L8 18.5a2 2 0 0 1-3-3z', more: 'M4 7h16M4 12h16M4 17h16', back: 'M15 5l-7 7 7 7', x: 'M6 6l12 12M18 6L6 18', lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3', find: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5', go: 'M9 5l7 7-7 7', shop: 'M4 10v10h16V10M3 10l2-6h14l2 6zM10 20v-6h4v6' };
const ic = k => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${IC[k]}"/></svg>`;
const G = '#f2b22c', H = '#b87608', R = '#c2185b';
const ART = {
  Ring: `<circle cx="32" cy="39" r="17" fill="none" stroke="${H}" stroke-width="6"/><circle cx="32" cy="38" r="17" fill="none" stroke="${G}" stroke-width="5"/><path d="M23 14h18l5 6-14 13-14-13z" fill="${R}"/><path d="M23 14l4 6h10l4-6M18 20h28M27 20l5 13 5-13" fill="none" stroke="#ff9cc0" stroke-width="1.5"/>`,
  Chain: Array.from({ length: 13 }, (_, i) => { const a = Math.PI * (i / 12), x = 32 - 24 * Math.cos(a), y = 12 + 38 * Math.sin(a); return `<ellipse cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" rx="5" ry="3" fill="none" stroke="${i % 2 ? H : G}" stroke-width="2.5" transform="rotate(${(90 - i * 15 + (i % 2 ? 25 : -25)).toFixed()} ${x.toFixed(1)} ${y.toFixed(1)})"/>`; }).join(''),
  Necklace: `<path d="M9 9c0 25 10 35 23 35S55 34 55 9" fill="none" stroke="${H}" stroke-width="7"/><path d="M9 9c0 24 10 33 23 33S55 33 55 9" fill="none" stroke="${G}" stroke-width="5"/>${[[13, 32], [20, 41], [44, 41], [51, 32]].map(p => `<circle cx="${p[0]}" cy="${p[1]}" r="4" fill="${R}" stroke="${G}" stroke-width="2"/>`).join('')}<path d="M32 41l8 8-8 11-8-11z" fill="${G}"/><circle cx="32" cy="49" r="4" fill="${R}"/>`,
  Earrings: [18, 46].map(x => `<circle cx="${x}" cy="13" r="6" fill="${G}"/><circle cx="${x}" cy="13" r="3" fill="${R}"/><path d="M${x} 19v7" stroke="${H}" stroke-width="2"/><path d="M${x - 11} 42a11 16 0 0 1 22 0z" fill="${G}"/><path d="M${x - 11} 42h22v4h-22z" fill="${H}"/>${[-8, 0, 8].map(d => `<circle cx="${x + d}" cy="51" r="3" fill="${R}"/>`).join('')}`).join(''),
  Bangle: `<ellipse cx="32" cy="35" rx="24" ry="19" fill="none" stroke="${H}" stroke-width="8"/><ellipse cx="32" cy="32" rx="24" ry="19" fill="none" stroke="${G}" stroke-width="7"/><ellipse cx="32" cy="32" rx="24" ry="19" fill="none" stroke="${R}" stroke-width="3" stroke-dasharray="3 7"/>`,
  Pendant: `<path d="M12 4l20 20L52 4" fill="none" stroke="${H}" stroke-width="2.5"/><circle cx="32" cy="25" r="4" fill="none" stroke="${G}" stroke-width="3"/><path d="M32 28c12 8 14 28 0 32-14-4-12-24 0-32z" fill="${G}"/><path d="M32 36c6 5 7 15 0 18-7-3-6-13 0-18z" fill="${R}"/>`
};
const pic = (cat, photo, big) => `<span class="pic ${big ? 'big' : ''}">${photo && photo.startsWith('data:image/') ? `<img src="${e(photo)}" alt="Photo of the item">` : `<svg viewBox="0 0 64 64" aria-hidden="true">${ART[cat] || ART.Ring}</svg>`}</span>`;
const btn = (label, a, x = '', c = '') => `<button class="b ${c}" data-a="${a}" data-x="${e(x)}">${t(label)}</button>`;
const inp = (label, m, o = {}) => { const v = m.split('.').reduce((q, k) => q?.[k], S) ?? ''; return `<label>${t(label)}<input id="${m.replace(/\./g, '-')}" data-m="${m}" value="${e(v)}" type="${o.type || 'text'}" ${o.n ? 'inputmode="decimal"' : ''} ${o.tel ? 'inputmode="tel"' : ''} ${o.ro ? 'readonly' : ''} ${o.max ? `maxlength="${o.max}"` : ''} placeholder="${e(o.ph || '')}" autocomplete="off"></label>`; };
const area = (label, m, ph = '') => { const v = m.split('.').reduce((q, k) => q?.[k], S) ?? ''; return `<label>${t(label)}<textarea id="${m.replace(/\./g, '-')}" data-m="${m}" placeholder="${e(ph)}">${e(v)}</textarea></label>`; };
const sel = (label, m, opts) => { const v = m.split('.').reduce((q, k) => q?.[k], S) ?? ''; return `<label>${t(label)}<select id="${m.replace(/\./g, '-')}" data-m="${m}">${opts.map(o => { const [a, b] = Array.isArray(o) ? o : [o, t(o)]; return `<option value="${e(a)}" ${String(a) === String(v) ? 'selected' : ''}>${e(b)}</option>`; }).join('')}</select></label>`; };
const chk = (label, m) => { const v = m.split('.').reduce((q, k) => q?.[k], S); return `<label class="ck"><input type="checkbox" id="${m.replace(/\./g, '-')}" data-m="${m}" ${v ? 'checked' : ''}><span>${e(label)}</span></label>`; };
const photoIn = m => { const v = m.split('.').reduce((q, k) => q?.[k], S); return `<div class="two"><label class="f">${v ? 'Change photo' : t('Add photo')}<input type="file" accept="image/*" id="${m.replace(/\./g, '-')}" data-photo="${m}"></label>${v ? '<span class="msg ok">Photo added</span>' : `<button class="b s" data-a="samplePhoto" data-x="${m}">Use sample photo</button>`}</div>`; };
const dl = rows => `<dl>${rows.filter(Boolean).map(([k, v, c]) => `<div class="${c || ''}"><dt>${k}</dt><dd>${v}</dd></div>`).join('')}</dl>`;
const logs = l => `<ol class="log">${[...l].reverse().map(x => `<li>${e(x.txt)}${x.note ? `<br>${e(x.note)}` : ''}<small>${e(x.by)}, ${tm(x.at)}</small>${x.photo ? (x.photo.startsWith('data:image/') ? `<img src="${e(x.photo)}" alt="Progress photo">` : '<small>Sample photo attached</small>') : ''}</li>`).join('')}</ol>`;
const taxRows = c => !c.tax ? [] : [['CGST', Math.ceil(c.tax / 2)], ['SGST', Math.floor(c.tax / 2)]].map(([k, v]) => [k + (c.pct ? ` ${Number(c.pct) / 2}%` : ''), inr(v)]);
const priceRows = c => dl([[t('Net weight'), gm(c.net)], [t('Wastage weight'), gm(c.waste)], [t('Making weight'), gm(c.mw)], [t('Metal value'), inr(c.metal)], [t('Wastage value'), inr(c.wasteVal)], [t('Making charge') + (c.minUsed ? ' (minimum)' : ''), inr(c.making)], c.stoneVal && [t('Stone value'), inr(c.stoneVal)], c.charges && [t('Other charges'), inr(c.charges)], c.disc && [t('Discount'), inr(-c.disc)], [t(c.tax ? 'Taxable value' : 'Subtotal'), inr(c.sub)], ...taxRows(c), [t('Item total'), inr(c.total), 't']]);
const repairRows = c => dl([['Labour', inr(c.labour)], c.gold && ['Added gold', inr(c.gold)], c.parts && ['Stones and parts', inr(c.parts)], c.charges && [t('Other charges'), inr(c.charges)], c.disc && [t('Discount'), inr(-c.disc)], [t(c.tax ? 'Taxable value' : 'Subtotal'), inr(c.sub)], ...taxRows(c), [t('Total'), inr(c.total), 't']]);

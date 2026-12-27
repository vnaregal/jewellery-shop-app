/* Sample data. Every name, number and rate here is invented for the demo. */
const DAY = 864e5;
const ymd = t => { const d = new Date(t); return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0'); };
const HSN = '7113', SAC = '998722', SAMPLE_GST = '29AAAAA0000A1Z' + Core.gstCheck('29AAAAA0000A1Z');
const TERMS = 'Please check the weight and purity before leaving the shop.\nGold is billed at the rate locked on booking, or on the day of sale.\nBring this bill for any return, exchange or repair.';
const SAMPLE_BILL = { email: 'shop@example.com', pan: '', upi: 'srilakshmi@example', terms: TERMS };
const CATS = () => [
  { n: 'Chain', w: '8', making: '500', min: '800' }, { n: 'Ring', w: '8', making: '500', min: '800' },
  { n: 'Necklace', w: '10', making: '650', min: '1500' }, { n: 'Earrings', w: '9', making: '600', min: '1000' },
  { n: 'Bangle', w: '7', making: '450', min: '1000' }, { n: 'Pendant', w: '8', making: '500', min: '800' }].map(c => ({ ...c, hsn: HSN }));
function blankShop(id, name, addr, phone, exp, gst = '', plan = 'Standard') {
  return { id, name, addr, phone, gst, email: '', pan: '', upi: '', terms: TERMS, plan, start: ymd(Date.now() - 200 * DAY), exp, blocked: false,
    set: { carats: ['24K', '22K', '18K'], cats: CATS(), tax: '3', repTax: '5', sac: SAC, staffDisc: '1000', prefix: 'INV', cancelDays: '1', dueDays: '0', cashLimit: '200000', panLimit: '200000', staffRates: true, staffReports: false },
    rates: [], cust: [], jobs: [], pays: [], inv: [], cn: [], seq: { order: 1000, repair: 500, sale: 300, inv: 0, cn: 0, pay: 0, cust: 0 } };
}
function seed() {
  const now = Date.now(), at = (d, h, m = 0) => { const x = new Date(now + d * DAY); x.setHours(h, m, 0, 0); return Math.min(x.getTime(), now - 60000); };
  const day = d => ymd(now + d * DAY);
  const A = blankShop('A', 'Sri Lakshmi Jewellers', 'Market Road, Hubballi', '555 0100', day(160), SAMPLE_GST); A.set.prefix = 'SLJ'; Object.assign(A, SAMPLE_BILL);
  A.rates = [
    { carat: '24K', rate: 1090900, at: at(-6, 10), by: 'Ramesh' }, { carat: '22K', rate: 1000000, at: at(-6, 10), by: 'Ramesh' }, { carat: '18K', rate: 818200, at: at(-6, 10), by: 'Ramesh' },
    { carat: '24K', rate: 1123600, at: at(0, 0, 5), by: 'Ramesh' }, { carat: '22K', rate: 1030000, at: at(0, 0, 5), by: 'Ramesh' }];
  A.cust = [
    { id: 'c1', name: 'Kavitha Hegde', mob: '5550111001', addr: 'Vidyanagar', pan: '', consent: true }, { id: 'c2', name: 'Manjunath Patil', mob: '5550111002', addr: 'Keshwapur', pan: '', consent: true },
    { id: 'c3', name: 'Shobha Kulkarni', mob: '5550111003', addr: 'Dharwad', pan: '', consent: false }, { id: 'c4', name: 'Iqbal Nadaf', mob: '5550111004', addr: 'Old Hubballi', pan: '', consent: true },
    { id: 'c5', name: 'Rekha Shetty', mob: '5550111005', addr: 'Gokul Road', pan: '', consent: true },
    { id: 'c6', name: 'Bellad Gift House', mob: '5550111006', addr: 'Lamington Road, Hubballi', pan: '', gst: '29BBBBB0000B1Z' + Core.gstCheck('29BBBBB0000B1Z'), consent: true }];
  const f = (cat, carat, gross, stone, sv, x = {}) => { const c = CATS().find(k => k.n === cat); return { cat, carat, desc: '', gross, stone, other: '', stoneVal: sv, charges: '', wType: '%', w: c.w, making: c.making, minMaking: c.min, discType: '₹', disc: '', tax: '3', smith: '', due: '', tag: '', huid: '', photo: '', ...x }; };
  const it = (n, form, st, rate, x = {}) => ({ n, f: form, st, rate, ver: [{ v: 1, at: at(-6, 11), by: 'Ramesh', f: { ...form }, rate }], log: [{ at: at(-6, 11), by: 'Ramesh', txt: 'Booked' }], ...x });
  A.jobs = [
    { id: '1001', type: 'order', cust: 'c1', st: 'IN_PROGRESS', at: at(-6, 11), log: [{ at: at(-6, 11), by: 'Ramesh', txt: 'Booked. 22K rate locked at ₹10,000.00' }],
      items: [it(1, f('Chain', '22K', '10.500', '0.500', '2000', { desc: 'Rope chain with red stones, 20 inch', smith: 'u3', due: day(1) }), 'QUALITY_CHECK', 1000000, { log: [{ at: at(-6, 11), by: 'Ramesh', txt: 'Booked' }, { at: at(-4, 10), by: 'Basavaraj', txt: 'Pending → In progress', note: 'Wire drawn, links started' }, { at: at(-1, 17), by: 'Basavaraj', txt: 'In progress → Quality check', note: 'Stones set and polished' }] })] },
    { id: '1002', type: 'order', cust: 'c3', st: 'IN_PROGRESS', at: at(-6, 15), log: [{ at: at(-6, 15), by: 'Suma', txt: 'Booked. 22K rate locked at ₹10,000.00, 18K at ₹8,182.00' }],
      items: [it(1, f('Necklace', '22K', '32.400', '2.400', '14500', { desc: 'Lakshmi haara, matte finish', smith: 'u3', due: day(-1) }), 'IN_PROGRESS', 1000000, { log: [{ at: at(-6, 15), by: 'Suma', txt: 'Booked' }, { at: at(-5, 12), by: 'Basavaraj', txt: 'Pending → In progress', note: 'Casting done' }] }),
        it(2, f('Earrings', '18K', '6.800', '0.800', '6000', { desc: 'Jhumka to match the haara', smith: 'u4', due: day(4) }), 'PENDING', 818200)] },
    { id: '1003', type: 'order', cust: 'c2', st: 'DRAFT', at: at(0, 0, 20), log: [{ at: at(0, 0, 20), by: 'Suma', txt: 'Draft saved' }],
      items: [{ n: 1, f: f('Ring', '18K', '4.200', '0.200', '3500', { desc: 'Engagement ring, one white stone', smith: 'u4', due: day(9) }), st: 'PENDING', rate: null, seen: null, ver: [], log: [] }] },
    { id: '501', type: 'repair', cust: 'c4', st: 'RECEIVED', at: at(-2, 12), f: { desc: 'Bangle with broken hinge', cat: 'Bangle', carat: '22K', weight: '12.350', cond: 'Hinge pin missing, one dent', complaint: 'Does not close', acc: 'Red box', due: day(3), smith: 'u3', photo: 'x', notes: '' },
      est: { labType: 'fixed', labour: '650', addGold: '0.250', parts: '', charges: '', disc: '', tax: '5' }, rate: null, log: [{ at: at(-2, 12), by: 'Suma', txt: 'Received' }, { at: at(-1, 11), by: 'Ramesh', txt: 'Price saved, waiting for the customer', note: 'New hinge pin needs 0.250 g of 22K' }] },
    { id: '502', type: 'repair', cust: 'c5', st: 'IN_PROGRESS', at: at(-3, 16), f: { desc: 'Chain, two broken links', cat: 'Chain', carat: '22K', weight: '8.120', cond: 'Two links open near the hook', complaint: 'Chain broke', acc: '', due: day(1), smith: 'u3', photo: 'x', notes: '' },
      est: { labType: 'fixed', labour: '400', addGold: '', parts: '', charges: '', disc: '', tax: '5' }, rate: null, quoted: 42000, ok: { at: at(-3, 16), by: 'Suma' }, log: [{ at: at(-3, 16), by: 'Suma', txt: 'Received' }, { at: at(-3, 16), by: 'Suma', txt: 'Customer agreed to ₹420.00', note: 'At the counter' }, { at: at(-3, 16), by: 'Suma', txt: 'Received → In repair' }] },
    { id: '503', type: 'repair', cust: 'c2', st: 'READY', at: at(-4, 11), f: { desc: 'Ring, stone reset', cat: 'Ring', carat: '18K', weight: '3.900', cond: '', complaint: 'One stone is loose', acc: '', due: day(1), smith: 'u4', photo: 'x' },
      est: { labType: 'fixed', labour: '300', addGold: '', parts: '', charges: '', disc: '', tax: '5' }, rate: null, quoted: 31500, ok: { at: at(-4, 11), by: 'Suma' }, fin: null, log: [{ at: at(-4, 11), by: 'Suma', txt: 'Received' }, { at: at(-4, 11), by: 'Suma', txt: 'Customer agreed to ₹315.00', note: 'At the counter' }, { at: at(-4, 11), by: 'Suma', txt: 'Received → In repair' }, { at: at(-1, 16), by: 'Nagaraj', txt: 'In repair → Ready', note: 'Stone reset and polished' }] },
    { id: '301', type: 'sale', cust: 'c5', st: 'DELIVERED', at: at(-6, 18), log: [{ at: at(-6, 18), by: 'Ramesh', txt: 'Invoice issued and items handed over' }],
      items: [{ n: 1, f: f('Chain', '22K', '7.300', '0.300', '7998.64', { desc: 'Gold chain with pendant', tag: 'C-118' }), st: 'READY', rate: 1000000, ver: [], log: [] }, { n: 2, f: f('Ring', '22K', '0.750', '0.050', '1348.74', { desc: 'Small stone ring', tag: 'R-042' }), st: 'READY', rate: 1000000, ver: [], log: [] }] }];
  A.pays = [
    { id: 'p1', no: 'RCP-1', job: '1001', kind: 'pay', method: 'Cash', amt: 2000000, ref: '', at: at(-6, 11), by: 'Ramesh' },
    { id: 'p2', no: 'RCP-2', job: '1001', kind: 'pay', method: 'Old gold', amt: 4800000, ref: '', at: at(-6, 11), by: 'Ramesh', og: { desc: 'Old bangle, worn', gross: '5.200', ded: '0.200', carat: '22K', loss: '4', rate: '10000', net: 5000, fine: 4800 } },
    { id: 'p3', no: 'RCP-3', job: '1002', kind: 'pay', method: 'UPI', amt: 7500000, ref: 'UPI 4417', at: at(-6, 15), by: 'Suma' },
    { id: 'p4', no: 'RCP-4', job: '301', kind: 'pay', method: 'Card', amt: 10000000, ref: 'Card 0921', at: at(-6, 18), by: 'Ramesh' }];
  Object.assign(A.seq, { order: 1003, repair: 503, sale: 301, pay: 4, cust: 6 });
  const B = blankShop('B', 'Nandi Gold Works', 'Station Road, Gadag', '555 0140', day(-4)); B.set.prefix = 'NGW';
  B.rates = [{ carat: '22K', rate: 1028000, at: at(0, 0, 5), by: 'Girish' }]; B.cust = [{ id: 'c1', name: 'Anand Desai', mob: '5550122001', addr: 'Gadag', pan: '', consent: true }];
  B.jobs = [{ id: '1001', type: 'order', cust: 'c1', st: 'BOOKED', at: at(-6, 13), log: [{ at: at(-6, 13), by: 'Girish', txt: 'Booked. 22K rate locked at ₹10,000.00' }], items: [it(1, f('Bangle', '22K', '18.000', '', '', { desc: 'Plain pair', smith: 'u3', due: day(5) }), 'PENDING', 1000000)] }];
  Object.assign(B.seq, { order: 1001, cust: 1 });
  return { v: 1, rep4: 1, lang: 'en', me: null, phone: null, auth: null, shop: null, q: '', flt: {}, form: {}, sheet: null, done: {}, shops: { A, B },
    users: [{ id: 'u1', name: 'Ramesh', mob: '5550110001', role: 'owner', shops: ['A'], on: true }, { id: 'u2', name: 'Suma', mob: '5550110002', role: 'staff', shops: ['A'], on: true }, { id: 'u3', name: 'Basavaraj', mob: '5550110003', role: 'goldsmith', shops: ['A', 'B'], on: true }, { id: 'u4', name: 'Nagaraj', mob: '5550110004', role: 'goldsmith', shops: ['A'], on: true }, { id: 'u5', name: 'Girish', mob: '5550110005', role: 'owner', shops: ['B'], on: true }, { id: 'u0', name: 'Platform admin', mob: '5550110000', role: 'admin', shops: [], on: true }] };
}

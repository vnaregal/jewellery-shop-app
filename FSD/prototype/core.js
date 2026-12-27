/* Money is held in paise and weight in milligrams, as whole numbers. SRS section 5. */
const Core = {
  // "10.5" -> 10500 with d=3. Returns NaN for negatives or text.
  num(s, d) {
    s = String(s ?? '').replace(/,/g, '').trim();
    if (s === '') return 0;
    const m = /^(\d*)(?:\.(\d*))?$/.exec(s);
    if (!m || (!m[1] && !m[2])) return NaN;
    const f = ((m[2] || '') + '0'.repeat(d + 1)).slice(0, d + 1);
    return Number(m[1] || 0) * 10 ** d + Core.div(Number(f), 10);
  },
  div: (a, b) => Math.floor((2 * a + b) / (2 * b)), // round half up
  wt: s => Core.num(s, 3),
  rs: s => Core.num(s, 2),

  weightError(f) {
    const g = Core.wt(f.gross), s = Core.wt(f.stone), o = Core.wt(f.other);
    if ([g, s, o].some(Number.isNaN)) return 'Weights must be numbers and cannot be negative.';
    if (g <= 0) return 'Enter the gross weight.';
    if (s + o >= g) return 'Stone and other weight must be less than the gross weight.';
    if (['stoneVal', 'charges', 'making', 'minMaking', 'w', 'disc'].some(k => Number.isNaN(Core.rs(f[k])))) return 'Amounts must be numbers and cannot be negative.';
    return '';
  },

  // f: form values as typed. rate: paise per gram for the item's carat.
  price(f, rate) {
    const n = (v, d) => Core.num(v, d) || 0;
    const net = Math.max(0, n(f.gross, 3) - n(f.stone, 3) - n(f.other, 3));
    const waste = f.wType === 'g' ? n(f.w, 3) : Core.div(net * n(f.w, 2), 10000);
    const mw = net + waste;
    const metal = Core.div(net * rate, 1000), wasteVal = Core.div(waste * rate, 1000);
    const calcMaking = Core.div(mw * n(f.making, 2), 1000), min = n(f.minMaking, 2);
    const making = Math.max(calcMaking, min);
    const stoneVal = n(f.stoneVal, 2), charges = n(f.charges, 2);
    const before = metal + wasteVal + making + stoneVal + charges;
    const disc = Math.min(before, f.discType === '%' ? Core.div(before * n(f.disc, 2), 10000) : n(f.disc, 2));
    const sub = before - disc, tax = Core.tax(sub, f.tax);
    return { net, waste, mw, rate, metal, wasteVal, calcMaking, making, minUsed: min > calcMaking, stoneVal, charges, before, disc, sub, tax, pct: f.tax, total: sub + tax };
  },

  repair(f, rate) {
    const n = (v, d) => Core.num(v, d) || 0;
    const labour = f.labType === 'g' ? Core.div(n(f.weight, 3) * n(f.labour, 2), 1000) : n(f.labour, 2);
    const gold = Core.div(n(f.addGold, 3) * rate, 1000);
    const parts = n(f.parts, 2), charges = n(f.charges, 2), before = labour + gold + parts + charges;
    const disc = Math.min(before, n(f.disc, 2)), sub = before - disc, tax = Core.tax(sub, f.tax);
    return { labour, gold, parts, charges, before, disc, sub, tax, pct: f.tax, total: sub + tax };
  },

  oldGold(f) {
    const n = (v, d) => Core.num(v, d) || 0;
    const net = Math.max(0, n(f.gross, 3) - n(f.ded, 3));
    const fine = Core.div(net * (10000 - Math.min(10000, n(f.loss, 2))), 10000);
    return { net, fine, value: Core.div(fine * n(f.rate, 2), 1000) };
  },
  // CGST and SGST are each half the rate and rounded on their own, so they are always equal.
  tax: (sub, pct) => 2 * Core.div(sub * (Core.num(pct, 2) || 0), 20000),
  // Splits an amount that already includes tax.
  inclusive(amt, pct) { const r = Core.num(pct, 2) || 0, tax = 2 * Core.div(amt * r, 2 * (10000 + r)); return { sub: amt - tax, tax }; },

  // GST number: state code, PAN, entity number, Z, check character.
  gstOk: g => /^\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/.test(g) && !!STATES[g.slice(0, 2)],
  gstCheck(g) { const C = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'; let s = 0; for (let i = 0; i < 14; i++) { const p = C.indexOf(g[i]) * (i % 2 ? 2 : 1); s += Math.floor(p / 36) + p % 36; } return C[(36 - s % 36) % 36]; },
  // 12345678 -> "One crore twenty three lakh forty five thousand six hundred seventy eight". Whole rupees.
  words(n) {
    const A = ['', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten', 'eleven', 'twelve', 'thirteen', 'fourteen', 'fifteen', 'sixteen', 'seventeen', 'eighteen', 'nineteen'], T = ['', '', 'twenty', 'thirty', 'forty', 'fifty', 'sixty', 'seventy', 'eighty', 'ninety'];
    const say = n => [[1e7, 'crore'], [1e5, 'lakh'], [1e3, 'thousand'], [100, 'hundred']].reduce((a, [k, w]) => { if (n >= k) { a.push(say(Math.floor(n / k)), w); n %= k; } return a; }, []).concat(n > 19 ? [T[Math.floor(n / 10)], A[n % 10]] : A[n]).filter(Boolean).join(' ');
    const s = n ? say(n) : 'zero'; return s[0].toUpperCase() + s.slice(1);
  },
  round: p => Core.div(p, 100) * 100
};
const STATES = { '01': 'Jammu and Kashmir', '02': 'Himachal Pradesh', '03': 'Punjab', '04': 'Chandigarh', '05': 'Uttarakhand', '06': 'Haryana', '07': 'Delhi', '08': 'Rajasthan', '09': 'Uttar Pradesh', 10: 'Bihar', 11: 'Sikkim', 12: 'Arunachal Pradesh', 13: 'Nagaland', 14: 'Manipur', 15: 'Mizoram', 16: 'Tripura', 17: 'Meghalaya', 18: 'Assam', 19: 'West Bengal', 20: 'Jharkhand', 21: 'Odisha', 22: 'Chhattisgarh', 23: 'Madhya Pradesh', 24: 'Gujarat', 26: 'Dadra and Nagar Haveli and Daman and Diu', 27: 'Maharashtra', 29: 'Karnataka', 30: 'Goa', 31: 'Lakshadweep', 32: 'Kerala', 33: 'Tamil Nadu', 34: 'Puducherry', 35: 'Andaman and Nicobar Islands', 36: 'Telangana', 37: 'Andhra Pradesh', 38: 'Ladakh', 97: 'Other Territory' };
if (typeof module !== 'undefined') module.exports = Core;

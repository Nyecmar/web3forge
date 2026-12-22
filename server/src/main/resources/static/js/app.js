/* Web3Forge terminal — dependency-free front-end for the Spring Boot API. */
(function () {
  'use strict';

  // ------------------------------------------------------------------ helpers
  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));
  const esc = (value) => String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  function fmt(value, maxDigits = 8) {
    if (value === null || value === undefined || value === '') return '—';
    const n = Number(value);
    if (!isFinite(n)) return '—';
    return n.toLocaleString('en-US', { minimumFractionDigits: 0, maximumFractionDigits: maxDigits });
  }

  function fmtFixed(value, digits = 2) {
    const n = Number(value);
    if (!isFinite(n)) return '—';
    return n.toLocaleString('en-US', { minimumFractionDigits: digits, maximumFractionDigits: digits });
  }

  function trimZeros(str) {
    return str.includes('.') ? str.replace(/0+$/, '').replace(/\.$/, '') : str;
  }

  function fmtPct(rate) {
    const n = Number(rate) * 100;
    if (!isFinite(n)) return '—';
    return n.toFixed(3).replace(/\.?0+$/, '') + '%';
  }

  function floorTo(value, decimals) {
    const factor = Math.pow(10, decimals);
    return Math.floor(value * factor + 1e-9) / factor;
  }

  function timeStr(ts) {
    return new Date(ts).toLocaleTimeString('zh-CN', { hour12: false });
  }

  async function api(path, options = {}) {
    const opts = { ...options, headers: { ...(options.headers || {}) } };
    if (opts.body !== undefined && typeof opts.body !== 'string') {
      opts.body = JSON.stringify(opts.body);
      opts.headers['Content-Type'] = 'application/json';
    }
    let res;
    try {
      res = await fetch(path, opts);
    } catch (e) {
      throw new Error('网络请求失败：' + e.message);
    }
    const text = await res.text();
    let data = null;
    if (text) {
      try { data = JSON.parse(text); } catch (e) { data = { message: text }; }
    }
    if (!res.ok) {
      const err = new Error((data && (data.message || data.error)) || ('HTTP ' + res.status));
      err.code = data && data.code;
      err.status = res.status;
      throw err;
    }
    return data;
  }

  async function copyText(text) {
    try {
      if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(text);
        return true;
      }
    } catch (e) { /* fall through to legacy path */ }
    try {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      const ok = document.execCommand('copy');
      ta.remove();
      return ok;
    } catch (e) {
      return false;
    }
  }

  function toast(message, kind = 'info', title) {
    const wrap = $('#toasts');
    if (!wrap) return;
    const titles = { success: '成功', error: '出错了', warn: '注意', info: '提示' };
    const el = document.createElement('div');
    el.className = 'toast ' + kind;
    el.innerHTML = `<span class="t-icon"></span><div class="toast-body"><div class="toast-title">${esc(title || titles[kind] || '提示')}</div><div class="toast-msg">${esc(message)}</div></div><button class="toast-close" type="button" aria-label="关闭">×</button>`;
    const remove = () => { el.classList.add('out'); setTimeout(() => el.remove(), 230); };
    el.querySelector('.toast-close').addEventListener('click', remove);
    wrap.appendChild(el);
    setTimeout(remove, kind === 'error' ? 7000 : 4200);
  }

  // ------------------------------------------------------------------ state
  const ASSET_COLORS = { BTC: '#f7931a', ETH: '#627eea', SOL: '#9945ff', USDT: '#26a17b', BNB: '#f3ba2f', POL: '#8247e5' };
  const STATUS_LABEL = { NEW: '未成交', PARTIALLY_FILLED: '部分成交', FILLED: '已成交', CANCELED: '已撤销', EXPIRED: '已失效', REJECTED: '已拒绝' };

  const state = {
    userId: null,
    symbol: 'ETH-USDT',
    markets: [],
    fees: { makerFeeRate: 0.0002, takerFeeRate: 0.0005 },
    book: { bids: [], asks: [], lastPrice: null },
    trades: [],
    openOrders: [],
    account: { available: {}, frozen: {}, total: {} },
    side: 'BUY',
    type: 'LIMIT',
    ws: null,
    wsConnected: false,
    wsRetry: null,
    prevLast: null,
    lastDir: '',
    activeView: 'trade'
  };

  const currentMarket = () => state.markets.find((m) => m.symbol === state.symbol) || {
    symbol: state.symbol, baseAsset: 'ETH', quoteAsset: 'USDT', priceScale: 2, quantityScale: 4, minQuantity: 0, minNotional: 0
  };
  const priceScaleOf = (symbol) => {
    const m = state.markets.find((x) => x.symbol === symbol);
    return m ? m.priceScale : 2;
  };

  function loadUserId() {
    let id = localStorage.getItem('w3f_user_id');
    if (!id) {
      id = 'trader-' + Math.random().toString(36).slice(2, 8);
      localStorage.setItem('w3f_user_id', id);
    }
    return id;
  }

  // ------------------------------------------------------------------ trading: rendering
  function notePrice(last) {
    if (last === null || last === undefined) return;
    if (state.prevLast !== null && Number(last) !== Number(state.prevLast)) {
      state.lastDir = Number(last) > Number(state.prevLast) ? 'up' : 'down';
    }
    state.prevLast = Number(last);
  }

  function renderMarketTabs() {
    $('#marketTabs').innerHTML = state.markets.map((m) =>
      `<button type="button" class="market-tab ${m.symbol === state.symbol ? 'active' : ''}" data-symbol="${esc(m.symbol)}">${esc(m.baseAsset)}<small>/${esc(m.quoteAsset)}</small></button>`
    ).join('');
  }

  function renderTicker() {
    const m = currentMarket();
    const summary = state.markets.find((x) => x.symbol === state.symbol);
    const last = state.book.lastPrice ?? (summary ? summary.lastPrice : null);
    notePrice(last);
    const lastEl = $('#tickerLast');
    lastEl.textContent = last === null || last === undefined ? '—' : fmtFixed(last, m.priceScale);
    lastEl.classList.remove('up', 'down');
    if (state.lastDir) lastEl.classList.add(state.lastDir);
    $('#tickerSub').textContent = `${m.baseAsset}/${m.quoteAsset} · 最新成交价`;
    $('#statHigh').textContent = summary && summary.high != null ? fmtFixed(summary.high, m.priceScale) : '—';
    $('#statLow').textContent = summary && summary.low != null ? fmtFixed(summary.low, m.priceScale) : '—';
    $('#statVol').textContent = summary && summary.baseVolume != null ? `${fmt(summary.baseVolume, 4)} ${m.baseAsset}` : '—';
    $('#statQuoteVol').textContent = summary && summary.quoteVolume != null ? `${fmt(summary.quoteVolume, 2)} ${m.quoteAsset}` : '—';
    $('#statFees').textContent = `Maker ${fmtPct(state.fees.makerFeeRate)} / Taker ${fmtPct(state.fees.takerFeeRate)}`;
    $$('.base-asset').forEach((el) => { el.textContent = m.baseAsset; });
    $$('.quote-asset').forEach((el) => { el.textContent = m.quoteAsset; });
    $('#feeRateLabel').textContent = fmtPct(state.fees.takerFeeRate);
  }

  function renderBook() {
    const m = currentMarket();
    const asks = (state.book.asks || []).slice(0, 10);
    const bids = (state.book.bids || []).slice(0, 10);
    let cumAsk = 0;
    const askRows = asks.map((lvl) => { cumAsk += Number(lvl.quantity); return { price: lvl.price, quantity: lvl.quantity, total: cumAsk }; });
    let cumBid = 0;
    const bidRows = bids.map((lvl) => { cumBid += Number(lvl.quantity); return { price: lvl.price, quantity: lvl.quantity, total: cumBid }; });
    const maxCum = Math.max(cumAsk, cumBid, 1e-12);
    const rowHtml = (row, cls) => {
      const pct = Math.min(100, (Number(row.total) / maxCum) * 100);
      return `<div class="ob-row ${cls}" data-price="${esc(row.price)}"><div class="ob-bar ${cls}-bar" style="width:${pct.toFixed(2)}%"></div><span class="ob-price ${cls === 'ask' ? 'down' : 'up'}">${fmtFixed(row.price, m.priceScale)}</span><span class="ob-qty">${fmt(row.quantity, m.quantityScale)}</span><span class="ob-total">${fmt(row.total, 4)}</span></div>`;
    };
    $('#obAsks').innerHTML = askRows.length ? askRows.slice().reverse().map((r) => rowHtml(r, 'ask')).join('') : '<div class="ob-empty">暂无卖单</div>';
    $('#obBids').innerHTML = bidRows.length ? bidRows.map((r) => rowHtml(r, 'bid')).join('') : '<div class="ob-empty">暂无买单</div>';

    const last = state.book.lastPrice;
    notePrice(last);
    const lastEl = $('#obLast');
    lastEl.textContent = last === null || last === undefined ? '—' : fmtFixed(last, m.priceScale);
    lastEl.classList.remove('up', 'down');
    if (state.lastDir) lastEl.classList.add(state.lastDir);

    const bestAsk = asks.length ? Number(asks[0].price) : null;
    const bestBid = bids.length ? Number(bids[0].price) : null;
    $('#obSpread').textContent = bestAsk !== null && bestBid !== null ? `价差 ${fmtFixed(bestAsk - bestBid, m.priceScale)}` : '价差 —';
    $('#bookHint').textContent = `买 ${bids.length} 档 · 卖 ${asks.length} 档`;
  }

  function renderTrades() {
    const m = currentMarket();
    const list = state.trades.slice(0, 60);
    $('#tapeCount').textContent = `${list.length} 笔`;
    if (!list.length) {
      $('#tapeList').innerHTML = '<div class="tape-empty">等待成交…</div>';
      return;
    }
    $('#tapeList').innerHTML = list.map((t) => {
      const cls = t.takerSide === 'BUY' ? 'up' : 'down';
      return `<div class="tape-row"><span class="t-time">${timeStr(t.timestamp)}</span><span class="t-price ${cls}">${fmtFixed(t.price, m.priceScale)}</span><span class="t-qty">${fmt(t.quantity, m.quantityScale)}</span></div>`;
    }).join('');
  }

  function renderOpenOrders() {
    const rows = state.openOrders;
    $('#openOrdersCount').textContent = `${rows.length} 笔`;
    if (!rows.length) {
      $('#openOrdersBody').innerHTML = '<tr><td colspan="8" class="empty">暂无委托，先领取体验金再下单吧</td></tr>';
      return;
    }
    $('#openOrdersBody').innerHTML = rows.map((o) => {
      const sideCls = o.side === 'BUY' ? 'buy' : 'sell';
      const statusCls = o.status === 'PARTIALLY_FILLED' ? 'partial' : '';
      const price = o.type === 'MARKET' ? '市价' : fmtFixed(o.price, priceScaleOf(o.symbol));
      return `<tr>
        <td class="dim">${timeStr(o.createdAt)}</td>
        <td>${esc(o.symbol)}</td>
        <td><span class="side-badge ${sideCls}">${o.side === 'BUY' ? '买入' : '卖出'}</span></td>
        <td>${price}</td>
        <td>${fmt(o.quantity, 8)}</td>
        <td>${fmt(o.filledQuantity, 8)}</td>
        <td><span class="status-badge ${statusCls}">${STATUS_LABEL[o.status] || o.status}</span></td>
        <td style="text-align:right"><button class="btn btn-xs btn-danger" data-cancel="${o.id}" type="button">撤单</button></td>
      </tr>`;
    }).join('');
  }

  function renderAccount() {
    const assets = [];
    for (const m of state.markets) {
      if (!assets.includes(m.baseAsset)) assets.push(m.baseAsset);
    }
    const quote = state.markets.length ? state.markets[0].quoteAsset : 'USDT';
    if (!assets.includes(quote)) assets.push(quote);
    for (const k of [...Object.keys(state.account.available || {}), ...Object.keys(state.account.frozen || {})]) {
      if (!assets.includes(k)) assets.push(k);
    }
    $('#accountBody').innerHTML = assets.map((asset) => {
      const available = (state.account.available || {})[asset] ?? 0;
      const frozen = (state.account.frozen || {})[asset] ?? 0;
      const color = ASSET_COLORS[asset] || '#3c5a9a';
      return `<tr><td><div class="asset-cell"><span class="asset-dot" style="background:${color}">${esc(asset.slice(0, 1))}</span>${esc(asset)}</div></td><td class="num">${fmt(available, 6)}</td><td class="num dim">${fmt(frozen, 6)}</td></tr>`;
    }).join('');
  }

  // ------------------------------------------------------------------ trading: ticket logic
  function bestPriceForSide() {
    if (state.side === 'BUY') {
      const ask = (state.book.asks || [])[0];
      if (ask) return Number(ask.price);
    } else {
      const bid = (state.book.bids || [])[0];
      if (bid) return Number(bid.price);
    }
    return state.book.lastPrice != null ? Number(state.book.lastPrice) : null;
  }

  function updateTotal() {
    const m = currentMarket();
    const limit = state.type === 'LIMIT';
    const price = limit ? Number($('#priceInput').value) : bestPriceForSide();
    const qty = Number($('#qtyInput').value);
    const totalEl = $('#totalText');
    const feeEl = $('#feeText');
    if (!isFinite(qty) || qty <= 0 || !price || !isFinite(price) || price <= 0) {
      totalEl.textContent = '—';
      feeEl.textContent = '—';
      return;
    }
    const notional = price * qty;
    totalEl.textContent = `${fmt(notional, 2)} ${m.quoteAsset}`;
    feeEl.textContent = `${fmt(notional * Number(state.fees.takerFeeRate), 4)} ${m.quoteAsset}`;
  }

  function updateTradeForm() {
    const m = currentMarket();
    const limit = state.type === 'LIMIT';
    const priceInput = $('#priceInput');
    priceInput.disabled = !limit;
    $('#tifWrap').classList.toggle('hidden', !limit);
    $('#priceHint').textContent = limit ? '限价' : '市价单按盘口最优价成交';
    priceInput.placeholder = limit ? fmtFixed(bestPriceForSide() ?? 0, m.priceScale) : '以盘口最优价成交';

    $$('.side-tab').forEach((b) => b.classList.toggle('active', b.dataset.side === state.side));
    $$('#typeSeg .seg-btn').forEach((b) => b.classList.toggle('active', b.dataset.type === state.type));
    const submit = $('#submitOrderBtn');
    submit.classList.toggle('buy', state.side === 'BUY');
    submit.classList.toggle('sell', state.side === 'SELL');
    submit.textContent = `${state.side === 'BUY' ? '买入' : '卖出'} ${m.baseAsset}`;

    const avail = state.side === 'BUY'
      ? Number((state.account.available || {})[m.quoteAsset] ?? 0)
      : Number((state.account.available || {})[m.baseAsset] ?? 0);
    $('#availText').textContent = `${fmt(avail, 6)} ${state.side === 'BUY' ? m.quoteAsset : m.baseAsset}`;
    $('#feeRateLabel').textContent = fmtPct(state.fees.takerFeeRate);
    updateTotal();
  }

  function prefillPrice(force) {
    if (state.type !== 'LIMIT') return;
    const input = $('#priceInput');
    if (!force && input.value) return;
    const ref = bestPriceForSide() ?? state.book.lastPrice;
    if (ref != null) input.value = trimZeros(Number(ref).toFixed(currentMarket().priceScale));
  }

  function applyPercent(pct) {
    const m = currentMarket();
    const limit = state.type === 'LIMIT';
    let price = limit ? Number($('#priceInput').value) : bestPriceForSide();
    if (!price || price <= 0) price = bestPriceForSide();
    if (!price || price <= 0) {
      toast('请先填写价格，或等待盘口出现报价', 'warn');
      return;
    }
    const feeRate = Number(state.fees.takerFeeRate || 0);
    let qty;
    if (state.side === 'BUY') {
      const avail = Number((state.account.available || {})[m.quoteAsset] ?? 0);
      qty = (avail * pct) / (price * (1 + feeRate));
    } else {
      qty = Number((state.account.available || {})[m.baseAsset] ?? 0) * pct;
    }
    qty = floorTo(qty, m.quantityScale || 4);
    if (!(qty > 0)) {
      toast('可用余额不足，请先领取体验金', 'warn');
      return;
    }
    $('#qtyInput').value = trimZeros(qty.toFixed(Math.min(m.quantityScale || 4, 8)));
    updateTotal();
  }

  function reportOrderResult(res) {
    const o = res.order;
    const trades = res.trades || [];
    let avg = null;
    if (trades.length) {
      let quote = 0;
      let base = 0;
      for (const t of trades) {
        quote += Number(t.quoteQuantity);
        base += Number(t.quantity);
      }
      avg = base > 0 ? quote / base : null;
    }
    const fillInfo = trades.length ? `，成交 ${fmt(o.filledQuantity, 8)} @ 均价 ${fmt(avg, 4)}` : '';
    switch (o.status) {
      case 'FILLED':
        toast(`订单 #${o.id} 全部成交${fillInfo}`, 'success', '成交回报');
        break;
      case 'NEW':
        toast(`限价单 #${o.id} 已挂单，等待对手方成交`, 'success', '委托已受理');
        break;
      case 'PARTIALLY_FILLED':
        toast(`订单 #${o.id} 部分成交${fillInfo}，剩余 ${fmt(o.remainingQuantity, 8)} 已挂单`, 'success', '部分成交');
        break;
      case 'EXPIRED':
        if (trades.length) {
          toast(`订单 #${o.id} 部分成交${fillInfo}，剩余 ${fmt(o.remainingQuantity, 8)} 已撤销（${o.rejectReason || ''}）`, 'warn', '部分成交后撤销');
        } else {
          toast(`订单 #${o.id} 未能成交，已撤销（${o.rejectReason || ''}）`, 'warn', '未成交');
        }
        break;
      case 'REJECTED':
        toast(`订单 #${o.id} 被拒绝：${o.rejectReason || '未知原因'}`, 'warn', '订单被拒绝');
        break;
      case 'CANCELED':
        toast(`订单 #${o.id} 已撤销：${o.rejectReason || ''}`, 'warn', '订单已撤销');
        break;
      default:
        toast(`订单 #${o.id} 状态：${o.status}`, 'info');
    }
  }

  async function submitOrder(e) {
    e.preventDefault();
    const limit = state.type === 'LIMIT';
    const qty = Number($('#qtyInput').value);
    const price = limit ? Number($('#priceInput').value) : null;
    if (!qty || qty <= 0) {
      toast('请输入大于 0 的数量', 'warn');
      return;
    }
    if (limit && (!price || price <= 0)) {
      toast('请输入大于 0 的价格', 'warn');
      return;
    }
    const payload = {
      userId: state.userId,
      symbol: state.symbol,
      side: state.side,
      type: state.type,
      timeInForce: limit ? $('#tifSelect').value : 'IOC',
      price: limit ? $('#priceInput').value.trim() : null,
      quantity: $('#qtyInput').value.trim()
    };
    const btn = $('#submitOrderBtn');
    btn.disabled = true;
    try {
      const res = await api('/api/v1/exchange/orders', { method: 'POST', body: payload });
      reportOrderResult(res);
      $('#qtyInput').value = '';
      await refreshAfterTrade();
    } catch (err) {
      toast(err.message, 'error', '下单失败' + (err.code ? ` · ${err.code}` : ''));
    } finally {
      btn.disabled = false;
      updateTradeForm();
    }
  }

  // ------------------------------------------------------------------ trading: data loading
  async function refreshMarkets() {
    const data = await api('/api/v1/exchange/markets');
    state.fees = { makerFeeRate: data.makerFeeRate, takerFeeRate: data.takerFeeRate };
    state.markets = data.markets || [];
    renderMarketTabs();
    renderTicker();
  }

  async function refreshBook() {
    const data = await api(`/api/v1/exchange/orderbook/${encodeURIComponent(state.symbol)}?depth=20`);
    if (data.symbol !== state.symbol) return;
    state.book = data;
    renderBook();
    renderTicker();
    updateTradeForm();
  }

  async function refreshTrades() {
    const data = await api(`/api/v1/exchange/trades/${encodeURIComponent(state.symbol)}?limit=60`);
    state.trades = data || [];
    renderTrades();
  }

  async function refreshAccount() {
    try {
      state.account = await api(`/api/v1/exchange/accounts/${encodeURIComponent(state.userId)}`);
    } catch (e) { /* keep previous snapshot */ }
    renderAccount();
    updateTradeForm();
  }

  async function refreshOrders() {
    try {
      state.openOrders = await api(`/api/v1/exchange/orders?userId=${encodeURIComponent(state.userId)}`);
    } catch (e) {
      state.openOrders = [];
    }
    renderOpenOrders();
  }

  async function refreshAfterTrade() {
    await Promise.allSettled([refreshAccount(), refreshOrders(), refreshMarkets()]);
    if (!state.wsConnected) {
      await Promise.allSettled([refreshBook(), refreshTrades()]);
    }
  }

  async function selectSymbol(symbol) {
    if (!symbol) return;
    state.symbol = symbol;
    state.book = { bids: [], asks: [], lastPrice: null };
    state.trades = [];
    state.lastDir = '';
    const summary = state.markets.find((x) => x.symbol === symbol);
    state.prevLast = summary && summary.lastPrice != null ? Number(summary.lastPrice) : null;
    renderMarketTabs();
    renderTicker();
    renderBook();
    renderTrades();
    subscribeWs();
    try {
      await Promise.all([refreshBook(), refreshTrades(), refreshOrders()]);
    } catch (err) {
      toast(err.message, 'error', '加载行情失败');
    }
    const input = $('#priceInput');
    if (input && state.type === 'LIMIT' && !input.value) prefillPrice(true);
    updateTradeForm();
  }

  async function faucetAll() {
    const btn = $('#btnFaucet');
    btn.disabled = true;
    try {
      const quote = state.markets.length ? state.markets[0].quoteAsset : 'USDT';
      const defaultAmounts = { USDT: 100000, ETH: 20, BTC: 2, SOL: 500 };
      const assets = new Set([quote]);
      for (const m of state.markets) assets.add(m.baseAsset);
      const granted = [];
      for (const asset of assets) {
        const amount = defaultAmounts[asset] ?? 100;
        await api('/api/v1/exchange/faucet', { method: 'POST', body: { userId: state.userId, asset, amount } });
        granted.push(`${fmt(amount, 0)} ${asset}`);
      }
      toast(`已向账户 ${state.userId} 发放体验金：${granted.join('、')}`, 'success', '体验金到账');
      await Promise.all([refreshAccount(), refreshMarkets()]);
    } catch (err) {
      toast(err.message, 'error', '领取失败');
    } finally {
      btn.disabled = false;
    }
  }

  async function changeUser() {
    const next = window.prompt('输入新的模拟账户 ID（2–32 位字母、数字、下划线或连字符）', state.userId);
    if (next === null) return;
    const id = next.trim();
    if (!/^[A-Za-z0-9_-]{2,32}$/.test(id)) {
      toast('账户 ID 只能包含字母、数字、下划线和连字符，长度 2–32', 'warn');
      return;
    }
    state.userId = id;
    localStorage.setItem('w3f_user_id', id);
    $('#userChip').textContent = id;
    toast(`已切换至账户 ${id}，请重新领取体验金`, 'info');
    await Promise.all([refreshAccount(), refreshOrders()]);
  }

  // ------------------------------------------------------------------ WebSocket
  function setWsStatus(online) {
    state.wsConnected = online;
    const pill = $('#wsPill');
    pill.classList.toggle('online', online);
    pill.classList.toggle('offline', !online);
    $('#wsText').textContent = online ? '实时行情已连接' : '行情重连中…';
  }

  function connectWs() {
    if (state.ws) {
      try { state.ws.onclose = null; state.ws.close(); } catch (e) { /* ignore */ }
    }
    const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
    let ws;
    try {
      ws = new WebSocket(`${proto}//${location.host}/ws/exchange`);
    } catch (e) {
      setWsStatus(false);
      state.wsRetry = setTimeout(connectWs, 2500);
      return;
    }
    state.ws = ws;
    ws.onopen = () => {
      setWsStatus(true);
      subscribeWs();
    };
    ws.onmessage = (ev) => {
      let msg;
      try { msg = JSON.parse(ev.data); } catch (e) { return; }
      handleWsMessage(msg);
    };
    ws.onclose = () => {
      setWsStatus(false);
      if (state.ws === ws) {
        clearTimeout(state.wsRetry);
        state.wsRetry = setTimeout(connectWs, 2000);
      }
    };
    ws.onerror = () => { try { ws.close(); } catch (e) { /* ignore */ } };
  }

  function subscribeWs() {
    if (state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify({ op: 'subscribe', symbol: state.symbol }));
    }
  }

  function handleWsMessage(msg) {
    switch (msg.type) {
      case 'snapshot':
        if (msg.symbol === state.symbol) {
          state.book = msg.orderbook;
          state.trades = msg.trades || [];
          renderBook();
          renderTrades();
          renderTicker();
          updateTradeForm();
        }
        break;
      case 'orderbook':
        if (msg.data && msg.data.symbol === state.symbol) {
          state.book = msg.data;
          renderBook();
          renderTicker();
          updateTradeForm();
        }
        break;
      case 'trade':
        if (msg.data && msg.data.symbol === state.symbol) {
          state.trades.unshift(msg.data);
          if (state.trades.length > 60) state.trades.length = 60;
          renderTrades();
        }
        break;
      default:
        break;
    }
  }

  // ------------------------------------------------------------------ trading: events
  function onBookClick(e) {
    const row = e.target.closest('.ob-row');
    if (!row) return;
    if (state.type !== 'LIMIT') {
      state.type = 'LIMIT';
      updateTradeForm();
    }
    $('#priceInput').value = row.dataset.price;
    updateTotal();
  }

  function bindTradeEvents() {
    $('#marketTabs').addEventListener('click', (e) => {
      const btn = e.target.closest('.market-tab');
      if (btn) selectSymbol(btn.dataset.symbol);
    });
    $$('.side-tab').forEach((btn) => btn.addEventListener('click', () => {
      state.side = btn.dataset.side;
      prefillPrice(false);
      updateTradeForm();
    }));
    $$('#typeSeg .seg-btn').forEach((btn) => btn.addEventListener('click', () => {
      state.type = btn.dataset.type;
      updateTradeForm();
    }));
    $('#priceInput').addEventListener('input', updateTotal);
    $('#qtyInput').addEventListener('input', updateTotal);
    $$('.pct-btn').forEach((btn) => btn.addEventListener('click', () => applyPercent(Number(btn.dataset.pct))));
    $('#orderForm').addEventListener('submit', submitOrder);
    $('#obAsks').addEventListener('click', onBookClick);
    $('#obBids').addEventListener('click', onBookClick);
    $('#openOrdersBody').addEventListener('click', async (e) => {
      const btn = e.target.closest('[data-cancel]');
      if (!btn) return;
      btn.disabled = true;
      try {
        await api(`/api/v1/exchange/orders/${btn.dataset.cancel}?userId=${encodeURIComponent(state.userId)}`, { method: 'DELETE' });
        toast(`委托 #${btn.dataset.cancel} 已撤单，冻结资金已释放`, 'success', '撤单成功');
        await refreshAfterTrade();
      } catch (err) {
        toast(err.message, 'error', '撤单失败' + (err.code ? ` · ${err.code}` : ''));
        btn.disabled = false;
      }
    });
    $('#btnFaucet').addEventListener('click', faucetAll);
    $('#btnChangeUser').addEventListener('click', changeUser);
  }

  // ------------------------------------------------------------------ wallet toolkit
  const walletStore = {};
  const keystoreStore = {};
  let seq = 0;

  function rememberWallet(data) {
    const key = 'w' + (++seq);
    walletStore[key] = { address: data.address, privateKey: data.privateKey, mnemonic: data.mnemonic || null };
    return key;
  }

  function valueRow(label, value, opts = {}) {
    const copy = opts.copy === false ? '' : `<button class="btn btn-xs btn-ghost" type="button" data-copy="${esc(value)}">复制</button>`;
    return `<div class="result-row"><div class="result-label"><span>${esc(label)}</span>${copy}</div><div class="result-value ${opts.strong ? 'strong' : ''}">${esc(value)}</div></div>`;
  }

  function secretRow(label, value, hint) {
    return `<div class="result-row"><div class="result-label"><span>${esc(label)}</span>${hint ? `<span>${esc(hint)}</span>` : ''}</div><div class="secret-box"><code class="secret-value blurred">${esc(value)}</code><div class="secret-actions"><button class="btn btn-xs btn-ghost" type="button" data-toggle-secret>显示</button><button class="btn btn-xs btn-ghost" type="button" data-copy="${esc(value)}">复制</button></div></div></div>`;
  }

  function walletHtml(data, key) {
    const parts = [];
    parts.push(valueRow('钱包地址（EIP-55）', data.address, { strong: true }));
    if (data.derivationPath) {
      parts.push(valueRow('派生路径', `${data.derivationPath}${data.index != null ? '（索引 ' + data.index + '）' : ''}`, { copy: false }));
    }
    if (data.mnemonic) parts.push(secretRow('助记词（请离线备份）', data.mnemonic, '默认模糊显示'));
    if (data.privateKey) parts.push(secretRow('私钥（请勿泄露）', data.privateKey, '默认模糊显示'));
    if (data.keystore) {
      const id = 'ks' + (++seq);
      keystoreStore[id] = { json: data.keystore, address: data.address };
      parts.push(`<div class="result-row"><div class="result-label"><span>Keystore JSON（V3 / scrypt）</span><span class="btn-row"><button class="btn btn-xs btn-ghost" type="button" data-copy="${esc(data.keystore)}">复制</button><button class="btn btn-xs btn-primary" type="button" data-keystore-id="${id}">下载 JSON</button></span></div><div class="result-value dim">已使用你设置的密码加密，可导入 MetaMask 等兼容钱包</div></div>`);
    }
    parts.push(`<div class="btn-row"><button class="btn btn-sm btn-ghost" type="button" data-use-wallet="${key}">填入签名与查询工具</button></div>`);
    return parts.join('');
  }

  function showWallet(containerId, data) {
    const key = rememberWallet(data);
    $(containerId).innerHTML = walletHtml(data, key);
  }

  function useWallet(key) {
    const w = walletStore[key];
    if (!w) return;
    if (w.privateKey) {
      ['#msgPrivateKey', '#txPrivateKey', '#nativePrivateKey', '#erc20PrivateKey'].forEach((sel) => {
        const el = $(sel);
        if (el) el.value = w.privateKey;
      });
    }
    if (w.mnemonic) {
      const dm = $('#deriveMnemonic');
      if (dm) dm.value = w.mnemonic;
    }
    if (w.address) {
      const ca = $('#chainAddress');
      if (ca) ca.value = w.address;
    }
    toast('已填入签名私钥、派生助记词与查询地址（仅保存在当前页面）', 'success', '已填充');
  }

  function downloadKeystore(id) {
    const ks = keystoreStore[id];
    if (!ks) return;
    const blob = new Blob([ks.json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `web3forge-keystore-${ks.address.slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast('Keystore 文件已开始下载，请妥善保管文件与密码', 'success');
  }

  async function generateWallet() {
    const body = { words: Number($('#genWords').value) };
    const password = $('#genPassword').value;
    if (password) body.password = password;
    const data = await api('/api/v1/wallets/generate', { method: 'POST', body });
    showWallet('#genResult', data);
    $('#deriveMnemonic').value = data.mnemonic;
    toast('新钱包已生成，请立即离线备份助记词与私钥', 'success', '钱包已创建');
  }

  async function importMnemonic() {
    const mnemonic = $('#impMnemonic').value.trim();
    if (!mnemonic) {
      toast('请输入助记词', 'warn');
      return;
    }
    const body = { mnemonic, passphrase: $('#impPassphrase').value, index: Number($('#impIndex').value || 0) };
    const password = $('#impPassword').value;
    if (password) body.password = password;
    const data = await api('/api/v1/wallets/import/mnemonic', { method: 'POST', body });
    showWallet('#importResult', data);
    $('#deriveMnemonic').value = data.mnemonic;
    toast('助记词校验通过，已派生账户', 'success', '导入成功');
  }

  async function importKey() {
    const privateKey = $('#impPrivateKey').value.trim();
    if (!privateKey) {
      toast('请输入私钥', 'warn');
      return;
    }
    const body = { privateKey };
    const password = $('#impKeyPassword').value;
    if (password) body.password = password;
    const data = await api('/api/v1/wallets/import/private-key', { method: 'POST', body });
    showWallet('#importKeyResult', data);
    toast('私钥有效，已计算对应地址', 'success', '导入成功');
  }

  async function deriveAccounts() {
    const mnemonic = $('#deriveMnemonic').value.trim();
    if (!mnemonic) {
      toast('请先填写助记词', 'warn');
      return;
    }
    const includeKeys = $('#deriveKeys').checked;
    const body = {
      mnemonic,
      passphrase: $('#impPassphrase').value,
      startIndex: Number($('#deriveStart').value || 0),
      count: Number($('#deriveCount').value || 5),
      includePrivateKeys: includeKeys
    };
    const data = await api('/api/v1/wallets/derive', { method: 'POST', body });
    const rows = data.accounts.map((a) => `<tr><td>${a.index}</td><td>${esc(a.path)}</td><td>${esc(a.address)} <button class="btn btn-xs btn-ghost" type="button" data-copy="${esc(a.address)}">复制</button></td>${includeKeys ? `<td><button class="btn btn-xs btn-ghost" type="button" data-copy="${esc(a.privateKey)}">复制私钥</button></td>` : ''}</tr>`).join('');
    $('#deriveResult').innerHTML = `<div class="result-row"><div class="result-label"><span>路径前缀 ${esc(data.pathPrefix)} · 起始索引 ${data.startIndex} · 共 ${data.accounts.length} 个地址</span></div><div style="overflow-x:auto"><table class="mini-table"><thead><tr><th>#</th><th>路径</th><th>地址</th>${includeKeys ? '<th>私钥</th>' : ''}</tr></thead><tbody>${rows}</tbody></table></div></div>`;
    toast(`已派生 ${data.accounts.length} 个地址`, 'success');
  }

  async function signMessage() {
    const body = { privateKey: $('#msgPrivateKey').value.trim(), message: $('#msgContent').value };
    const data = await api('/api/v1/wallets/sign-message', { method: 'POST', body });
    $('#signMessageResult').innerHTML = valueRow('签名账户', data.address, { strong: true }) + valueRow('签名（r ‖ s ‖ v，65 字节 hex）', data.signature);
    $('#verifyAddress').value = data.address;
    $('#verifyMessage').value = data.message;
    $('#verifySignature').value = data.signature;
    toast('消息签名完成，已自动填入下方验签表单', 'success');
  }

  async function verifyMessage() {
    const body = {
      address: $('#verifyAddress').value.trim(),
      message: $('#verifyMessage').value,
      signature: $('#verifySignature').value.trim()
    };
    const data = await api('/api/v1/wallets/verify-message', { method: 'POST', body });
    $('#verifyResult').innerHTML = `<div class="result-row"><div class="result-label"><span>验签结果</span><span class="ok-badge ${data.valid ? 'ok' : 'bad'}">${data.valid ? '✓ 签名有效' : '✗ 签名无效'}</span></div><div class="result-value">恢复出的签名地址：${esc(data.recoveredAddress || '无法恢复（签名格式错误）')}</div></div>`;
  }

  async function signTx() {
    const type = $('#txType').value;
    const body = {
      privateKey: $('#txPrivateKey').value.trim(),
      type,
      chainId: Number($('#txChainId').value),
      nonce: $('#txNonce').value.trim(),
      gasLimit: $('#txGasLimit').value.trim(),
      to: $('#txTo').value.trim(),
      value: $('#txValue').value.trim() || '0',
      data: $('#txData').value.trim()
    };
    if (type === 'legacy') {
      body.gasPrice = $('#txGasPrice').value.trim();
    } else {
      body.maxPriorityFeePerGas = $('#txPriorityFee').value.trim();
      body.maxFeePerGas = $('#txMaxFee').value.trim();
    }
    const data = await api('/api/v1/wallets/sign-transaction', { method: 'POST', body });
    $('#signTxResult').innerHTML = valueRow('交易哈希', data.txHash, { strong: true })
      + valueRow('签名账户 from', data.from)
      + valueRow('交易参数', `${data.type} · chainId ${data.chainId} · nonce ${data.nonce}`, { copy: false })
      + secretRow('原始交易 rawTransaction（可复制后广播）', data.rawTransaction, '已自动填入广播输入框');
    $('#rawTxInput').value = data.rawTransaction;
    const chainId = Number($('#txChainId').value);
    const want = chainId === 11155111 ? 'sepolia' : (chainId === 1 ? 'ethereum' : null);
    const gw = $('#gatewayNetwork');
    if (want && Array.from(gw.options).some((o) => o.value === want)) gw.value = want;
    toast('交易已在本地签名，rawTransaction 已填入「广播与一键转账」', 'success', '签名完成');
  }

  // ------------------------------------------------------------------ chain gateway
  const NATIVE_SYMBOL = { ethereum: 'ETH', sepolia: 'ETH', polygon: 'POL', bsc: 'BNB' };

  function hostOf(url) {
    try { return new URL(url).host; } catch (e) { return url; }
  }

  async function loadNetworks() {
    try {
      const data = await api('/api/v1/chain/networks');
      const opts = (data.networks || []).map((n) => `<option value="${esc(n.name)}">${esc(n.name)} · ${esc(hostOf(n.rpcUrl))}</option>`).join('');
      ['#chainNetwork', '#gatewayNetwork'].forEach((sel) => {
        const el = $(sel);
        if (el) el.innerHTML = opts;
      });
      for (const sel of ['#chainNetwork', '#gatewayNetwork']) {
        const el = $(sel);
        const preferred = ['sepolia', 'ethereum'].find((p) => Array.from(el.options).some((o) => o.value === p));
        if (preferred) el.value = preferred;
      }
    } catch (err) {
      toast('加载网络列表失败：' + err.message, 'error');
    }
  }

  function renderKV(container, entries, raw) {
    const grid = `<div class="kv-grid">${entries.map(([k, v]) => `<div class="kv"><span>${esc(k)}</span><b>${esc(v ?? '—')}</b></div>`).join('')}</div>`;
    const details = raw ? `<details class="raw"><summary>查看原始 JSON</summary><pre>${esc(JSON.stringify(raw, null, 2))}</pre></details>` : '';
    $(container).innerHTML = grid + details;
  }

  function chainAddressValue() {
    const address = $('#chainAddress').value.trim();
    if (!address) throw new Error('请输入查询地址（可先用钱包工具生成并点击「填入签名与查询工具」）');
    return address;
  }

  async function queryBalance() {
    const network = $('#chainNetwork').value;
    const address = chainAddressValue();
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/balance/${encodeURIComponent(address)}`);
    const symbol = NATIVE_SYMBOL[data.network] || 'ETH';
    renderKV('#chainQueryResult', [
      ['网络', data.network],
      ['地址', data.address],
      ['原生余额', `${data.balance} ${symbol}`],
      ['余额（wei）', data.balanceWei]
    ], data);
  }

  async function queryNonce() {
    const network = $('#chainNetwork').value;
    const address = chainAddressValue();
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/nonce/${encodeURIComponent(address)}`);
    renderKV('#chainQueryResult', [['网络', data.network], ['地址', data.address], ['下一个 Nonce', data.nonce]], data);
  }

  async function queryGas() {
    const network = $('#chainNetwork').value;
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/gas-price`);
    renderKV('#chainQueryResult', [
      ['网络', data.network],
      ['Gas Price', `${data.gasPriceGwei} gwei`],
      ['Gas Price（wei）', data.gasPriceWei]
    ], data);
  }

  async function queryToken() {
    const network = $('#chainNetwork').value;
    const token = $('#tokenAddress').value.trim();
    const owner = chainAddressValue();
    if (!token) throw new Error('请输入 Token 合约地址');
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/token/${encodeURIComponent(token)}/balance/${encodeURIComponent(owner)}`);
    renderKV('#chainQueryResult', [
      ['网络', data.network],
      ['Token 合约', data.token],
      ['符号', data.symbol || '未知'],
      ['精度', String(data.decimals)],
      ['持有地址', data.owner],
      ['余额', `${data.formatted} ${data.symbol || ''}`.trim()],
      ['原始数量', data.balance]
    ], data);
  }

  async function queryTx() {
    const network = $('#chainNetwork').value;
    const hash = $('#txHashQuery').value.trim();
    if (!hash) throw new Error('请输入交易哈希');
    try {
      const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/tx/${encodeURIComponent(hash)}`);
      renderKV('#chainQueryResult', [
        ['网络', network],
        ['交易哈希', data.transactionHash],
        ['执行结果', data.success ? '成功 (status 0x1)' : `失败 (${data.status})`],
        ['区块高度', String(data.blockNumber)],
        ['Gas Used', String(data.gasUsed)],
        ['From', data.from || '—'],
        ['To', data.to || '—'],
        ['事件日志数', String(data.logCount)]
      ], data);
    } catch (err) {
      if (err.status === 404) {
        $('#chainQueryResult').innerHTML = `<div class="result-empty">交易 ${esc(hash)} 尚未被确认，或节点未找到该回执。</div>`;
        toast('交易未找到或仍在打包中', 'warn');
        return;
      }
      throw err;
    }
  }

  async function broadcastTx() {
    const network = $('#gatewayNetwork').value;
    const rawTransaction = $('#rawTxInput').value.trim();
    if (!rawTransaction) throw new Error('请先粘贴已签名的 rawTransaction');
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/broadcast`, { method: 'POST', body: { rawTransaction } });
    renderKV('#transferResult', [['网络', data.network], ['交易哈希', data.txHash]], data);
    $('#txHashQuery').value = data.txHash;
    toast(`交易已广播：${data.txHash}`, 'success', '广播成功');
  }

  function renderTransferResult(data, title) {
    const native = data.asset === 'NATIVE';
    const fee = (wei) => `${fmt(Number(wei) / 1e9, 6)} gwei`;
    const entries = [
      ['交易哈希', data.txHash],
      ['发送方 from', data.from],
      [native ? '收款地址' : 'Token 合约', native ? data.recipient : data.tokenContract],
      [native ? '转账金额（wei）' : '转账数量（最小单位）', String(data.amount)],
      ['Chain ID / Nonce', `${data.chainId} / ${data.nonce}`],
      ['Gas Limit', String(data.gasLimit)],
      ['Max Fee / Priority Fee', `${fee(data.maxFeePerGas)} / ${fee(data.maxPriorityFeePerGas)}`]
    ];
    if (!native) entries.splice(3, 0, ['实际收款地址', data.recipient]);
    renderKV('#transferResult', entries, data);
    toast(`${title}已广播，交易哈希 ${data.txHash}`, 'success', '转账已发送');
  }

  async function sendNative() {
    const network = $('#gatewayNetwork').value;
    const body = { privateKey: $('#nativePrivateKey').value.trim(), to: $('#nativeTo').value.trim(), amount: $('#nativeAmount').value.trim() };
    if (!body.privateKey || !body.to || !body.amount) throw new Error('请填写私钥、收款地址与金额');
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/transfer/native`, { method: 'POST', body });
    $('#txHashQuery').value = data.txHash;
    renderTransferResult(data, '原生币转账');
  }

  async function sendErc20() {
    const network = $('#gatewayNetwork').value;
    const body = {
      privateKey: $('#erc20PrivateKey').value.trim(),
      token: $('#erc20Token').value.trim(),
      to: $('#erc20To').value.trim(),
      amount: $('#erc20Amount').value.trim()
    };
    if (!body.privateKey || !body.token || !body.to || !body.amount) throw new Error('请填写私钥、Token 合约、收款地址与数量');
    const data = await api(`/api/v1/chain/${encodeURIComponent(network)}/transfer/erc20`, { method: 'POST', body });
    $('#txHashQuery').value = data.txHash;
    renderTransferResult(data, 'ERC-20 转账');
  }

  // ------------------------------------------------------------------ wallet events & navigation
  function onClick(selector, handler) {
    const el = $(selector);
    if (!el) return;
    el.addEventListener('click', async () => {
      if (el.disabled) return;
      el.disabled = true;
      try {
        await handler();
      } catch (err) {
        toast(err && err.message ? err.message : String(err), 'error', '操作失败' + (err && err.code ? ` · ${err.code}` : ''));
      } finally {
        el.disabled = false;
      }
    });
  }

  function bindWalletEvents() {
    onClick('#btnGenerate', generateWallet);
    onClick('#btnImportMnemonic', importMnemonic);
    onClick('#btnImportKey', importKey);
    onClick('#btnDerive', deriveAccounts);
    onClick('#btnSignMessage', signMessage);
    onClick('#btnVerifyMessage', verifyMessage);
    onClick('#btnSignTx', signTx);
    onClick('#btnQueryBalance', queryBalance);
    onClick('#btnQueryNonce', queryNonce);
    onClick('#btnQueryGas', queryGas);
    onClick('#btnQueryToken', queryToken);
    onClick('#btnQueryTx', queryTx);
    onClick('#btnBroadcast', broadcastTx);
    onClick('#btnSendNative', sendNative);
    onClick('#btnSendErc20', sendErc20);
    $('#txType').addEventListener('change', () => {
      const legacy = $('#txType').value === 'legacy';
      $('#eip1559Fields').style.display = legacy ? 'none' : '';
      $('#legacyFields').style.display = legacy ? '' : 'none';
    });
  }

  function bindDelegatedEvents() {
    document.addEventListener('click', async (e) => {
      const copyBtn = e.target.closest('[data-copy]');
      if (copyBtn) {
        const ok = await copyText(copyBtn.getAttribute('data-copy') || '');
        toast(ok ? '已复制到剪贴板' : '复制失败，请手动选择文本复制', ok ? 'success' : 'warn');
        return;
      }
      const toggle = e.target.closest('[data-toggle-secret]');
      if (toggle) {
        const box = toggle.closest('.secret-box');
        const valueEl = box ? box.querySelector('.secret-value') : null;
        if (valueEl) {
          valueEl.classList.toggle('blurred');
          toggle.textContent = valueEl.classList.contains('blurred') ? '显示' : '隐藏';
        }
        return;
      }
      const dl = e.target.closest('[data-keystore-id]');
      if (dl) {
        downloadKeystore(dl.getAttribute('data-keystore-id'));
        return;
      }
      const use = e.target.closest('[data-use-wallet]');
      if (use) useWallet(use.getAttribute('data-use-wallet'));
    });
  }

  function switchView(view) {
    const target = view === 'wallet' ? 'wallet' : 'trade';
    state.activeView = target;
    $$('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === target));
    $$('.view').forEach((v) => v.classList.toggle('active', v.id === 'view-' + target));
    if (location.hash !== '#' + target) history.replaceState(null, '', '#' + target);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  function bindNav() {
    $$('.nav-btn').forEach((b) => b.addEventListener('click', () => switchView(b.dataset.view)));
    window.addEventListener('hashchange', () => {
      const h = (location.hash || '').replace('#', '');
      switchView(h === 'wallet' ? 'wallet' : 'trade');
    });
  }

  async function init() {
    state.userId = loadUserId();
    $('#userChip').textContent = state.userId;
    bindNav();
    bindTradeEvents();
    bindWalletEvents();
    bindDelegatedEvents();
    const initialHash = (location.hash || '').replace('#', '');
    switchView(initialHash === 'wallet' ? 'wallet' : 'trade');

    try {
      await refreshMarkets();
      const preferred = state.markets.find((m) => m.symbol === 'ETH-USDT') || state.markets[0];
      if (preferred) state.symbol = preferred.symbol;
    } catch (err) {
      toast('无法连接后端服务：' + err.message, 'error', '初始化失败');
    }
    renderMarketTabs();
    renderTicker();
    renderAccount();
    renderBook();
    renderTrades();
    renderOpenOrders();
    await Promise.allSettled([selectSymbol(state.symbol), refreshAccount(), refreshOrders()]);
    connectWs();
    loadNetworks();
    // Keep ticker statistics fresh even if no WebSocket events arrive.
    setInterval(() => {
      if (state.activeView === 'trade' && document.visibilityState === 'visible') {
        refreshMarkets().catch(() => {});
      }
    }, 5000);
  }

  document.addEventListener('DOMContentLoaded', init);
})();

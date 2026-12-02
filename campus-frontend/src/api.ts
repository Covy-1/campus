// 后端请求封装：token 管理 + Result 统一处理。
//
// 后端响应结构是 Result<T> = { code, message, data }：
//   code === 'OK' 表示成功；其他 code（SLOT_FULL / NOT_CURRENT_GRABBER 等）
//   是业务结果而不是服务器错误——前端按 code 分支处理，绝不解析文案。

/// <reference types="vite/client" />

import { createGrabRequestClient } from './grabRequests';
export type { GrabResult } from './grabRequests';

export interface ApiResult<T> {
  code: string;
  message: string;
  data: T;
}

const storageNamespace = import.meta.env?.VITE_CAMPUS_STORAGE_NAMESPACE || 'campus';
const tokenKey = `${storageNamespace}_token`;
const userKey = `${storageNamespace}_user`;
let token: string | null = localStorage.getItem(tokenKey);
let currentUserId: number | null = null;
try { currentUserId = token ? JSON.parse(localStorage.getItem(userKey) || 'null') : null; } catch { /* 无效本地身份按未登录处理。 */ }

export function getToken() { return token; }
export function getUserId() { return currentUserId; }

export async function issueToken(userId: number): Promise<string> {
  const resp = await fetch('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ userId }),
  });
  if (!resp.ok) throw new Error('登录服务暂时不可用，请确认服务已启动后重试');
  const body = (await resp.json()) as ApiResult<{ token: string; userId: number }>;
  if (body.code !== 'OK') throw new Error(body.message);
  return body.data.token;
}

export async function login(userId: number): Promise<string> {
  token = await issueToken(userId);
  currentUserId = userId;
  localStorage.setItem(tokenKey, token!);
  localStorage.setItem(userKey, JSON.stringify(userId));
  return token!;
}

/** 恢复浏览器存储和模块内存中的请求身份。 */
export function restoreIdentity(tok: string | null, userId: number | null) {
  token = tok;
  currentUserId = userId;
  if (tok) localStorage.setItem(tokenKey, tok);
  if (userId !== null) localStorage.setItem(userKey, JSON.stringify(userId));
}

export function logout() {
  token = null;
  currentUserId = null;
  localStorage.removeItem(tokenKey);
  localStorage.removeItem(userKey);
  window.dispatchEvent(new Event('campus:logout'));
}

export class BizError extends Error {
  code: string;
  constructor(code: string, message: string) {
    super(message);
    this.code = code;
  }
}

/** 发请求并返回 data；code 非 OK 时抛 BizError（带业务码） */
async function request<T>(path: string, method = 'GET', body?: unknown, requestId?: string): Promise<T> {
  const requestToken = token;
  const headers: Record<string, string> = {};
  if (requestToken) headers['Authorization'] = `Bearer ${requestToken}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (requestId) headers['X-Request-Id'] = requestId;
  const resp = await fetch(path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (resp.status === 401) {
    // 已切换身份时，旧请求的 401 不能把新会话退出。
    if (token === requestToken) { logout(); location.hash = '#/'; }
    throw new BizError('UNAUTHORIZED', '会话已过期，请重新登录');
  }
  if (!resp.ok && !(requestId && [400, 409].includes(resp.status))) {
    throw new BizError('HTTP_ERROR', '服务暂时不可用，请稍后重试');
  }
  // 后端所有 long 都序列化为 string；仅金额转安全整数，ID 保留原始字符串。
  const result = JSON.parse(await resp.text(), (key, value) => {
    if (['rewardCents', 'amountCents', 'availableCents', 'frozenCents'].includes(key)) {
      const amount = Number(value);
      if (!Number.isSafeInteger(amount)) throw new BizError('INVALID_AMOUNT', '金额数据超出可显示范围');
      return amount;
    }
    return value;
  }) as ApiResult<T>;
  if (result.code !== 'OK') throw new BizError(result.code, result.message);
  return result.data;
}

// ── 任务 ──────────────────────────────────────────────
export interface ErrandCard {
  /** 后端以字符串返回：雪花 ID 超过 JS 安全整数（2^53），
   *  按 number 解析会截断精度，全程必须按 string 处理 */
  id: string;
  title: string;
  status: string;
  type: string;
  rewardCents: number;
  slotTotal: number;
  slotTaken: number;
  publisherId: string;
  grabberId: string;
  round: number;
  role: string;
  availableActions: string[];
}

export interface StatusChange {
  time: string; from: string; to: string; round: number; operatorId: string;
}

const grabRequests = createGrabRequestClient({
  storageNamespace,
  identity: () => ({ userId: currentUserId, token }),
  unauthorized: () => { logout(); location.hash = '#/'; },
});

type PublishRequest = { title: string; rewardCents: number; slotTotal: 1; type?: string };

const pendingPublications = new Map<string, string>();

async function publish(req: PublishRequest) {
  const key = 'campus.publish:' + currentUserId + ':' +
    JSON.stringify([req.title, req.rewardCents, req.slotTotal, req.type ?? 'DELIVERY']);
  let requestId = pendingPublications.get(key);
  try { requestId ??= sessionStorage.getItem(key) ?? undefined; } catch { /* 内存中仍可重试。 */ }
  requestId ??= crypto.randomUUID();
  pendingPublications.set(key, requestId);
  try { sessionStorage.setItem(key, requestId); } catch { /* 内存中仍可重试。 */ }
  const result = await request<{ errandId: string; status: string }>('/api/errands', 'POST', req, requestId);
  if (pendingPublications.get(key) === requestId) {
    pendingPublications.delete(key);
    try { sessionStorage.removeItem(key); } catch { /* 存储不可用。 */ }
  }
  return result;
}

export const api = {
  creditSelf: () => request<{ score: number; windowDays: number; events: { type: string; description: string; delta: number; refId: string; time: string }[] }>('/api/credit/self'),
  creditRanking: (campusId = 1, limit = 20) => request<{ userId: string; score: number }[]>(`/api/credit/ranking?campusId=${campusId}&limit=${limit}`),
  health: () => request<{ status: string }>('/api/health'),
  list: (campusId = 1, status?: string) =>
    request<ErrandCard[]>(`/api/errands?campusId=${campusId}${status ? `&status=${status}` : ''}`),
  mine: (role: 'PUBLISHED_BY_ME' | 'GRABBED_BY_ME') =>
    request<ErrandCard[]>(`/api/errands/mine?role=${role}`),
  detail: (id: string) => request<ErrandCard>(`/api/errands/${id}`),
  timeline: (id: string) => request<StatusChange[]>(`/api/errands/${id}/timeline`),
  publish,
  grab: async (id: string, expectedRound?: number) => {
    const operationUser = currentUserId;
    const operationToken = token;
    const original = grabRequests.pending(id);
    const round = original?.expectedRound ?? expectedRound ?? (await request<ErrandCard>(`/api/errands/${id}`)).round;
    if (currentUserId !== operationUser || token !== operationToken) {
      throw new BizError('IDENTITY_CHANGED', '登录身份已变化，请在当前身份下重新操作');
    }
    return grabRequests.grab(id, round);
  },
  pendingGrab: grabRequests.pending,
  recoverGrab: grabRequests.recover,
  action: (id: string, name: 'confirm' | 'pickup' | 'deliver' | 'settle' | 'cancel' | 'dispute', expectedRound?: number) => {
    if (name === 'confirm' && (!Number.isInteger(expectedRound) || expectedRound! < 0)) {
      return Promise.reject(new BizError('INVALID_ROUND', '确认轮次无效，请刷新任务后重试'));
    }
    // 确认使用点击时的轮次；不得自动读取新轮次并替用户确认新的占位。
    return request<unknown>(`/api/errands/${id}/${name}`, 'POST', name === 'confirm' ? { expectedRound } : undefined);
  },
  arbitrate: (id: string, favor: 'RUNNER' | 'PUBLISHER') =>
    request<{ result: string }>(`/api/errands/${id}/arbitrate`, 'POST', { favor }),
  wallet: () => request<{ availableCents: number; frozenCents: number }>('/api/wallet'),
  ledger: () => request<{
    time: string; direction: string; amountCents: number;
    refType: string; refId: string; bizNo: string;
  }[]>('/api/wallet/ledger'),
  notifications: () => request<{
    id: string; errandId: string; type: string; content: string; time: string;
  }[]>('/api/notifications'),
  unread: async () => {
    const result = await request<{ count: number | string }>('/api/notifications/unread');
    return { count: Number(result.count) };
  },
};

/** 金额展示：分 -> 元 */
export function yuan(cents: number): string {
  return `¥${(cents / 100).toFixed(2)}`;
}

export const STATUS_TEXT: Record<string, string> = {
  DRAFT: '草稿', PUBLISHED: '待抢单', LOCKED: '待确认', ACCEPTED: '待取货',
  PICKED_UP: '配送中', DELIVERED: '待确认完成', SETTLED: '已结算',
  CLOSED: '已关闭', CANCELLED: '已取消', DISPUTED: '争议中', REFUNDED: '已退款',
};

export const ACTION_TEXT: Record<string, string> = {
  GRAB: '抢单', CONFIRM: '确认接单', PICKUP: '取货', DELIVER: '送达',
  SETTLE: '确认完成（结算）', CANCEL: '取消并退款', DISPUTE: '发起争议',
  ARBITRATE: '仲裁',
};

export const TYPE_TEXT: Record<string, string> = { DELIVERY: '跑腿配送', BUY: '帮我买', QUEUE: '代排队', OTHER: '其他帮忙' };
export const TYPE_ICON: Record<string, string> = { DELIVERY: 'package', BUY: 'bag', QUEUE: 'clock', OTHER: 'grid' };

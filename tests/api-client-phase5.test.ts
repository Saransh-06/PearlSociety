import { describe, it, expect, beforeEach, vi } from 'vitest';
import {
  ApiError,
  adminLogin,
  approveSubmission,
  changeAdminPassword,
  fetchResidentDashboard,
  fetchResidentSocietyLedger,
  listPublicBuildings,
  listPublicFlats,
  listPublicSocieties,
  logout,
  rejectSubmission,
  residentSignup,
  setAccessToken,
  setOnSessionExpired,
  uploadPaymentProof,
  verifyOtp,
} from '../lib/api-client';

describe('Phase 5 Java API Client', () => {
  beforeEach(() => {
    setAccessToken(null);
    setOnSessionExpired(null);
    vi.restoreAllMocks();
  });

  it('verifyOtp stores access token in memory and uses credentials: include', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          success: true,
          data: {
            access_token: 'jwt-123',
            token_type: 'Bearer',
            expires_in: 900,
            user: { id: 1, email: 'a@example.com', full_name: 'Alice', email_verified: true, memberships: [] },
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    const session = await verifyOtp({ email: 'a@example.com', otp: '123456', purpose: 'login' });

    expect(session.access_token).toBe('jwt-123');
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/auth\/otp\/verify$/),
      expect.objectContaining({ credentials: 'include', method: 'POST' })
    );
  });

  it('refreshes access token once on 401 and retries original request', async () => {
    setAccessToken('expired-jwt');
    const fetchMock = vi
      .fn()
      // 1st call: 401
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ success: false, error: { code: 'UNAUTHENTICATED', message: 'Expired' } }),
          { status: 401, headers: { 'Content-Type': 'application/json' } }
        )
      )
      // 2nd call: /auth/refresh succeeds
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ success: true, data: { access_token: 'fresh-jwt', token_type: 'Bearer', expires_in: 900 } }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      // 3rd call: retried dashboard succeeds
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            success: true,
            data: { society: { id: 1, name: 'Pearl Society', slug: 'pearl' }, flats: [], invoices: [] },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      );
    vi.stubGlobal('fetch', fetchMock);

    const dash = await fetchResidentDashboard(1);

    expect(dash.society.name).toBe('Pearl Society');
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock.mock.calls[1][0]).toMatch(/\/auth\/refresh$/);
    expect(fetchMock.mock.calls[1][1]).toMatchObject({ credentials: 'include', method: 'POST' });
  });

  it('invokes sessionExpired handler when refresh fails on 401', async () => {
    setAccessToken('expired-jwt');
    const onExpired = vi.fn();
    setOnSessionExpired(onExpired);

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ success: false, error: { code: 'UNAUTHENTICATED', message: 'Expired' } }), {
          status: 401,
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ success: false, error: { code: 'INVALID_SESSION', message: 'Expired' } }), {
          status: 401,
        })
      );
    vi.stubGlobal('fetch', fetchMock);

    await expect(fetchResidentDashboard(1)).rejects.toBeInstanceOf(ApiError);
    expect(onExpired).toHaveBeenCalledTimes(1);
  });

  it('uploadPaymentProof sends multipart FormData and X-Idempotency-Key', async () => {
    setAccessToken('valid-jwt');
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({ success: true, data: { submission_id: 10, flat_id: 4, status: 'matched' } }),
        { status: 201 }
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    const file = new File([new Uint8Array([1, 2, 3])], 'proof.png', { type: 'image/png' });
    const res = await uploadPaymentProof(1, file, { flatId: 4, idempotencyKey: 'idem-abc' });

    expect(res.status).toBe('matched');
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toMatch(/\/resident\/societies\/1\/payments\/submissions$/);
    expect(init.body).toBeInstanceOf(FormData);
    expect((init.headers as Headers).get('X-Idempotency-Key')).toBe('idem-abc');
    expect((init.headers as Headers).get('Authorization')).toBe('Bearer valid-jwt');
  });

  it('approveSubmission, rejectSubmission, and logout hit expected endpoints', async () => {
    setAccessToken('admin-jwt');
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(new Response(JSON.stringify({ success: true, data: {} }), { status: 200 }))
    );
    vi.stubGlobal('fetch', fetchMock);

    await approveSubmission(1, 15, { bank_transaction_id: 5, notes: 'OK' });
    await rejectSubmission(1, 16, 'Invalid receipt');
    await logout();

    expect(fetchMock.mock.calls[0][0]).toMatch(/\/admin\/societies\/1\/submissions\/15\/approve$/);
    expect(fetchMock.mock.calls[1][0]).toMatch(/\/admin\/societies\/1\/submissions\/16\/reject$/);
    expect(fetchMock.mock.calls[2][0]).toMatch(/\/auth\/logout$/);
  });

  it('public directory, residentSignup, adminLogin, and changeAdminPassword hit expected endpoints', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(new Response(JSON.stringify({ success: true, data: [] }), { status: 200 }))
    );
    vi.stubGlobal('fetch', fetchMock);

    await listPublicSocieties();
    await listPublicBuildings(1);
    await listPublicFlats(1, 2);
    await residentSignup({ full_name: 'Alice', email: 'alice@example.com', society_id: 1, building_id: 2, flat_id: 4 });
    await adminLogin({ society_id: 1, email: 'admin@example.com', password: 'Password123456' });
    setAccessToken('admin-jwt');
    await changeAdminPassword({ society_id: 1, current_password: 'Password123456', new_password: 'NewPassword123456!' });

    expect(fetchMock.mock.calls[0][0]).toMatch(/\/public\/societies$/);
    expect(fetchMock.mock.calls[1][0]).toMatch(/\/public\/societies\/1\/buildings$/);
    expect(fetchMock.mock.calls[2][0]).toMatch(/\/public\/societies\/1\/flats\?building_id=2$/);
    expect(fetchMock.mock.calls[3][0]).toMatch(/\/auth\/resident\/signup$/);
    expect(fetchMock.mock.calls[4][0]).toMatch(/\/auth\/admin\/login$/);
    expect(fetchMock.mock.calls[5][0]).toMatch(/\/auth\/admin\/change-password$/);
  });

  it('fetchResidentSocietyLedger calls redacted transparency endpoint', async () => {
    setAccessToken('res-jwt');
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ success: true, data: { items: [], pagination: { page: 1, page_size: 20, total_items: 0, total_pages: 0 } } }), { status: 200 })
    );
    vi.stubGlobal('fetch', fetchMock);

    await fetchResidentSocietyLedger(1);
    expect(fetchMock.mock.calls[0][0]).toMatch(/\/resident\/societies\/1\/society-ledger\?page=1&page_size=20$/);
  });
});

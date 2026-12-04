// PEARL SOCIETY — TYPED JAVA BACKEND API CLIENT
// "Smart Society. Seamless Payments."

export const API_BASE_URL =
  process.env.NEXT_PUBLIC_API_URL?.replace(/\/+$/, '') || 'http://localhost:8080/api/v1';

export class ApiError extends Error {
  public readonly status: number;
  public readonly code: string;
  public readonly details?: unknown;
  public readonly requestId?: string;

  constructor(status: number, code: string, message: string, details?: unknown, requestId?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.details = details;
    this.requestId = requestId;
  }
}

export interface ApiEnvelope<T> {
  success: boolean;
  data?: T;
  error?: {
    code: string;
    message: string;
    details?: unknown;
  };
  meta?: {
    requestId?: string;
    timestamp?: string;
  };
}

export interface PaginationMeta {
  page: number;
  page_size: number;
  total_items: number;
  total_pages: number;
}

export interface PaginatedResult<T> {
  items: T[];
  pagination: PaginationMeta;
}

export type UserRole = 'resident' | 'treasurer' | 'admin';
export type MembershipStatus = 'pending' | 'active' | 'suspended' | 'removed' | 'rejected';

export interface FlatLink {
  flat_id: number;
  unit_number: string;
  is_primary: boolean;
}

export interface MembershipInfo {
  membership_id: number;
  society_id: number;
  society_name: string;
  slug: string;
  role: UserRole;
  status: MembershipStatus;
  must_change_password?: boolean;
  flats: FlatLink[];
}

export interface CurrentUser {
  id: number;
  email: string;
  full_name: string;
  phone?: string;
  email_verified: boolean;
  has_password?: boolean;
  memberships: MembershipInfo[];
}

export interface AuthSessionResponse {
  access_token: string;
  token_type: string;
  expires_in: number;
  portal?: 'resident' | 'admin';
  must_change_password?: boolean;
  user: CurrentUser;
}

export interface PublicBuildingOption {
  id: number;
  name: string;
}

export interface PublicFlatOption {
  id: number;
  building_id?: number | null;
  building_name?: string | null;
  unit_number: string;
}

export interface SocietySummary {
  id: number;
  name: string;
  slug: string;
  registration_number?: string;
}

export interface SocietyFlatOption {
  id: number;
  unit_number: string;
  floor_number?: number;
  building_name?: string;
}

export interface InvoiceRecord {
  id: number;
  flat_id: number;
  unit_number: string;
  billing_period: string;
  category?: string;
  title?: string | null;
  bill_batch_id?: number | null;
  description?: string;
  due_date: string;
  total_amount: number;
  paid_amount: number;
  balance_amount: number;
  status: 'unpaid' | 'partially_paid' | 'paid' | 'overdue' | 'cancelled';
  display_status?: string;
  created_at: string;
}

export interface ResidentFlatSummary {
  flat_id: number;
  unit_number: string;
  building_name?: string;
  monthly_maintenance: number;
  is_primary: boolean;
  outstanding_balance: number;
}

export interface ResidentDashboardData {
  society: {
    id: number;
    name: string;
    slug: string;
    registration_number?: string;
    upi_id?: string;
    resident_society_ledger_enabled?: boolean;
  };
  flats: ResidentFlatSummary[];
  invoices: InvoiceRecord[];
}

export interface SocietyTransparencyLedgerRecord {
  flat_unit: string;
  payment_date: string;
  amount_credited: number;
  status: 'settled';
  billing_periods?: string | null;
}

export interface SubmissionRecord {
  id: number;
  flat_id: number;
  unit_number?: string;
  user_id?: number;
  resident_name?: string;
  resident_email?: string;
  proof_mime_type?: string;
  proof_size_bytes?: number;
  extracted_amount: number | null;
  extracted_utr: string | null;
  extracted_normalized_utr: string | null;
  extracted_date: string | null;
  extracted_time?: string | null;
  extracted_recipient?: string | null;
  extracted_payer?: string | null;
  extracted_payment_app?: string | null;
  extracted_displayed_status?: string | null;
  ai_confidence?: Record<string, number> | null;
  gemini_model?: string | null;
  ai_processing_status?: string | null;
  ai_error_message?: string | null;
  status: string;
  review_notes?: string | null;
  matched_bank_tx_id?: number | null;
  created_at: string;
  updated_at?: string;
}

export interface UploadSubmissionResponse {
  submission_id?: number;
  id?: number;
  flat_id: number;
  status: string;
  decision_case?: string;
  message?: string;
  review_notes?: string;
  extraction?: {
    amount: number | null;
    utr: string | null;
    transaction_date: string | null;
    recipient: string | null;
    payer_name: string | null;
    confidence?: Record<string, number>;
    missing_fields?: string[];
  };
}

export interface LedgerRecord {
  id: number;
  flat_id: number;
  unit_number: string;
  submission_id: number;
  bank_transaction_id?: number;
  decision_id?: number;
  amount_credited: number;
  normalized_utr: string;
  payment_date: string;
  verification_method: string;
  posted_at: string;
}

export interface AdminDashboardData {
  society: {
    id: number;
    name: string;
    slug: string;
    registration_number?: string;
    upi_id?: string;
  };
  metrics: {
    total_flats: number;
    total_billed: number;
    total_collected: number;
    total_outstanding: number;
    unpaid_count: number;
    partially_paid_count: number;
    paid_count: number;
    overdue_count: number;
  };
}

export interface AdminFlatSummary {
  flat_id: number;
  unit_number: string;
  building_name?: string;
  monthly_maintenance: number;
  active: boolean;
  total_billed: number;
  total_paid: number;
  outstanding: number;
}

export interface BankImportRecord {
  id: number;
  source_type: 'csv' | 'xlsx' | 'pdf' | 'png' | 'jpg' | 'webp';
  document_type?: 'bank_statement' | 'transaction_receipt' | 'mixed' | 'unreadable' | string;
  circular_proof_warning?: boolean;
  original_filename: string;
  total_rows_parsed: number;
  transactions_imported: number;
  duplicates_skipped: number;
  rows_skipped?: number;
  rows_failed: number;
  parse_warnings?: string[] | string | null;
  import_status: string;
  confirmed_at?: string | null;
  confirmed_by?: number | null;
  created_at: string;
}

export interface BankTransactionRecord {
  id: number;
  import_id: number;
  import_filename?: string | null;
  normalized_utr: string | null;
  raw_utr: string | null;
  amount: number | null;
  currency?: string;
  transaction_date: string | null;
  payer_name?: string;
  raw_narration?: string;
  record_type?: 'statement_row' | 'transaction_receipt' | string;
  direction?: 'credit' | 'debit' | 'unknown' | string;
  payment_app?: string | null;
  extraction_status?: string;
  missing_fields_json?: string[] | string | null;
  circular_proof_match?: boolean;
  is_consumed: boolean;
  is_confirmed?: boolean;
  consumed_by_ledger_id?: number | null;
  consumed_at?: string | null;
}

export interface DecisionRecord {
  id: number;
  submission_id: number;
  decided_by: number;
  decided_by_name: string;
  decision: 'approved' | 'rejected';
  reason?: string;
  linked_bank_transaction_id?: number;
  created_at: string;
}

export interface AuditLogRecord {
  id: number;
  actor_user_id?: number;
  actor_name?: string;
  action: string;
  entity_type: string;
  entity_id?: number;
  details?: unknown;
  request_id?: string;
  created_at: string;
}

export interface NotificationRecord {
  id: number;
  society_id: number;
  notification_type: string;
  title: string;
  body: string;
  reference_id?: number;
  reference_type?: string;
  is_read: boolean;
  created_at: string;
}

export interface JoinRequestItem {
  membership_id: number;
  user_id: number;
  full_name: string;
  email: string;
  flat_id: number;
  unit_number: string;
  created_at: string;
}

export interface MembershipListItem {
  membership_id: number;
  user_id: number;
  full_name: string;
  email: string;
  role: UserRole;
  status: MembershipStatus;
  approved_at?: string;
  created_at: string;
}

// In-memory access token only (refresh token stays in HttpOnly cookie ps_refresh)
let accessToken: string | null = null;
let refreshPromise: Promise<string | null> | null = null;
let onSessionExpiredHandler: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function getAccessToken(): string | null {
  return accessToken;
}

export function setOnSessionExpired(handler: (() => void) | null) {
  onSessionExpiredHandler = handler;
}

export async function tryRefreshAccessToken(): Promise<string | null> {
  if (refreshPromise) return refreshPromise;
  refreshPromise = (async () => {
    try {
      const res = await fetch(`${API_BASE_URL}/auth/refresh`, {
        method: 'POST',
        credentials: 'include',
      });
      if (!res.ok) {
        accessToken = null;
        return null;
      }
      const json: ApiEnvelope<{ access_token: string }> = await res.json();
      if (json.success && json.data?.access_token) {
        accessToken = json.data.access_token;
        return accessToken;
      }
      accessToken = null;
      return null;
    } catch {
      return null;
    } finally {
      refreshPromise = null;
    }
  })();
  return refreshPromise;
}

async function apiRequest<T>(
  path: string,
  options: RequestInit = {},
  { auth = true, retryOn401 = true }: { auth?: boolean; retryOn401?: boolean } = {}
): Promise<T> {
  const headers = new Headers(options.headers || {});
  if (auth && accessToken) {
    headers.set('Authorization', `Bearer ${accessToken}`);
  }
  if (!(options.body instanceof FormData) && options.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  const res = await fetch(`${API_BASE_URL}${path}`, {
    ...options,
    headers,
    credentials: path.startsWith('/auth') ? 'include' : options.credentials,
  });

  if (res.status === 401 && auth && retryOn401) {
    const newToken = await tryRefreshAccessToken();
    if (newToken) {
      return apiRequest<T>(path, options, { auth, retryOn401: false });
    }
    onSessionExpiredHandler?.();
  }

  let json: ApiEnvelope<T> | null = null;
  try {
    json = await res.json();
  } catch {
    throw new ApiError(res.status, 'INVALID_RESPONSE', `Server returned HTTP ${res.status}`);
  }

  if (!res.ok || !json?.success) {
    throw new ApiError(
      res.status,
      json?.error?.code || 'REQUEST_FAILED',
      json?.error?.message || `Request failed with HTTP ${res.status}`,
      json?.error?.details,
      json?.meta?.requestId
    );
  }

  return json.data as T;
}

// --- Auth & Profile ---

export function signup(payload: { email: string; full_name: string; phone?: string }) {
  return apiRequest<{ message: string; expires_in_seconds: number; resend_cooldown_seconds: number }>(
    '/auth/signup',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function residentSignup(payload: {
  full_name: string;
  email: string;
  phone?: string;
  society_id: number;
  building_id?: number;
  flat_id?: number;
  flat_unit_number?: string;
  password?: string;
}) {
  return apiRequest<{ message: string; expires_in_seconds: number; resend_cooldown_seconds: number }>(
    '/auth/resident/signup',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function adminLogin(payload: { society_id: number; email: string; password: string }) {
  return apiRequest<{
    message: string;
    purpose: 'admin_login';
    society_id: number;
    must_change_password: boolean;
    expires_in_seconds: number;
    resend_cooldown_seconds: number;
  }>('/auth/admin/login', { method: 'POST', body: JSON.stringify(payload) }, { auth: false });
}

export function residentLogin(payload: { email: string; password: string }) {
  return apiRequest<AuthSessionResponse>(
    '/auth/resident/login',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function setOrChangeResidentPassword(payload: {
  current_password?: string;
  new_password: string;
}) {
  return apiRequest<{ message: string }>('/auth/resident/password', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function residentForgotPassword(payload: { email: string }) {
  return apiRequest<{ message: string; expires_in_seconds: number; resend_cooldown_seconds: number }>(
    '/auth/resident/forgot-password',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function residentResetPassword(payload: { email: string; otp: string; new_password: string }) {
  return apiRequest<{ message: string }>(
    '/auth/resident/reset-password',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function changeAdminPassword(payload: {
  society_id: number;
  current_password: string;
  new_password: string;
}) {
  return apiRequest<{ message: string }>('/auth/admin/change-password', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function adminForgotPassword(payload: { society_id: number; email: string }) {
  return apiRequest<{ message: string; expires_in_seconds: number; resend_cooldown_seconds: number }>(
    '/auth/admin/forgot-password',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function adminResetPassword(payload: {
  society_id: number;
  email: string;
  otp: string;
  new_password: string;
}) {
  return apiRequest<{ message: string }>(
    '/auth/admin/reset-password',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export function requestOtp(payload: { email: string; purpose: 'signup_verification' | 'login' | 'admin_login' }) {
  return apiRequest<{ message: string; expires_in_seconds: number; resend_cooldown_seconds: number }>(
    '/auth/otp/request',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

export async function verifyOtp(payload: {
  email: string;
  otp: string;
  purpose: 'signup_verification' | 'login' | 'admin_login';
  society_id?: number;
}): Promise<AuthSessionResponse> {
  const data = await apiRequest<AuthSessionResponse>(
    '/auth/otp/verify',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
  setAccessToken(data.access_token);
  return data;
}

export function listPublicSocieties(query?: string): Promise<SocietySummary[]> {
  const qs = query ? `?query=${encodeURIComponent(query)}` : '';
  return apiRequest<SocietySummary[]>(`/public/societies${qs}`, {}, { auth: false });
}

export function listPublicBuildings(societyId: number): Promise<PublicBuildingOption[]> {
  return apiRequest<PublicBuildingOption[]>(`/public/societies/${societyId}/buildings`, {}, { auth: false });
}

export function listPublicFlats(societyId: number, buildingId?: number): Promise<PublicFlatOption[]> {
  const qs = buildingId ? `?building_id=${buildingId}` : '';
  return apiRequest<PublicFlatOption[]>(`/public/societies/${societyId}/flats${qs}`, {}, { auth: false });
}

export async function logout(): Promise<void> {
  try {
    await apiRequest('/auth/logout', { method: 'POST' }, { auth: false });
  } finally {
    setAccessToken(null);
  }
}

export function fetchCurrentUser(): Promise<CurrentUser> {
  return apiRequest<CurrentUser>('/users/me');
}

// --- Societies & Join ---

export function listSocieties(query?: string): Promise<SocietySummary[]> {
  const qs = query ? `?query=${encodeURIComponent(query)}` : '';
  return apiRequest<SocietySummary[]>(`/societies${qs}`);
}

export function listSocietyFlats(societyId: number): Promise<SocietyFlatOption[]> {
  return apiRequest<SocietyFlatOption[]>(`/societies/${societyId}/flats`);
}

export function requestJoinSociety(
  societyId: number,
  payload: { flat_unit_number: string; message?: string; building_id?: number }
) {
  return apiRequest<{ membership_id: number; society_id: number; status: string }>(
    `/societies/${societyId}/join-requests`,
    { method: 'POST', body: JSON.stringify(payload) }
  );
}

// --- Resident Portal ---

export function fetchResidentDashboard(societyId: number): Promise<ResidentDashboardData> {
  return apiRequest<ResidentDashboardData>(`/resident/societies/${societyId}/dashboard`);
}

export function fetchResidentSubmissions(
  societyId: number,
  page = 1,
  pageSize = 20
): Promise<PaginatedResult<SubmissionRecord>> {
  return apiRequest<PaginatedResult<SubmissionRecord>>(
    `/resident/societies/${societyId}/payments/submissions?page=${page}&page_size=${pageSize}`
  );
}

export function fetchResidentLedger(
  societyId: number,
  page = 1,
  pageSize = 20
): Promise<PaginatedResult<LedgerRecord>> {
  return apiRequest<PaginatedResult<LedgerRecord>>(
    `/resident/societies/${societyId}/ledger?page=${page}&page_size=${pageSize}`
  );
}

export function fetchResidentSocietyLedger(
  societyId: number,
  page = 1,
  pageSize = 20
): Promise<PaginatedResult<SocietyTransparencyLedgerRecord>> {
  return apiRequest<PaginatedResult<SocietyTransparencyLedgerRecord>>(
    `/resident/societies/${societyId}/society-ledger?page=${page}&page_size=${pageSize}`
  );
}

export function uploadPaymentProof(
  societyId: number,
  file: File,
  opts: { flatId?: number; hintText?: string; idempotencyKey?: string } = {}
): Promise<UploadSubmissionResponse> {
  const formData = new FormData();
  formData.append('file', file);
  if (opts.flatId !== undefined) formData.append('flat_id', String(opts.flatId));
  if (opts.hintText) formData.append('hint_text', opts.hintText);

  const headers: Record<string, string> = {};
  if (opts.idempotencyKey) {
    headers['X-Idempotency-Key'] = opts.idempotencyKey;
  }

  return apiRequest<UploadSubmissionResponse>(
    `/resident/societies/${societyId}/payments/submissions`,
    { method: 'POST', body: formData, headers }
  );
}

export async function fetchProofBlobUrl(societyId: number, submissionId: number): Promise<{ url: string; mimeType: string }> {
  const headers = new Headers();
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  let res = await fetch(`${API_BASE_URL}/societies/${societyId}/payments/submissions/${submissionId}/proof`, { headers });
  if (res.status === 401) {
    const refreshed = await tryRefreshAccessToken();
    if (refreshed) {
      headers.set('Authorization', `Bearer ${refreshed}`);
      res = await fetch(`${API_BASE_URL}/societies/${societyId}/payments/submissions/${submissionId}/proof`, { headers });
    }
  }
  if (!res.ok) {
    throw new ApiError(res.status, 'PROOF_FETCH_FAILED', `Could not load payment proof (HTTP ${res.status})`);
  }
  const blob = await res.blob();
  return { url: URL.createObjectURL(blob), mimeType: blob.type };
}

// --- Admin / Treasurer Portal ---

export function fetchAdminDashboard(societyId: number): Promise<AdminDashboardData> {
  return apiRequest<AdminDashboardData>(`/admin/societies/${societyId}/dashboard`);
}

export function fetchAdminFlatsSummary(societyId: number): Promise<AdminFlatSummary[]> {
  return apiRequest<AdminFlatSummary[]>(`/admin/societies/${societyId}/flats/summary`);
}

export function fetchAdminSubmissions(
  societyId: number,
  status?: string,
  page = 1,
  pageSize = 20
): Promise<PaginatedResult<SubmissionRecord>> {
  const params = new URLSearchParams({ page: String(page), page_size: String(pageSize) });
  if (status && status !== 'all') params.set('status', status);
  return apiRequest<PaginatedResult<SubmissionRecord>>(
    `/admin/societies/${societyId}/submissions?${params.toString()}`
  );
}

export function approveSubmission(
  societyId: number,
  submissionId: number,
  payload: {
    bank_transaction_id?: number;
    notes?: string;
    verified_utr?: string;
    verified_amount?: number;
    verified_date?: string;
  }
) {
  return apiRequest(`/admin/societies/${societyId}/submissions/${submissionId}/approve`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function rejectSubmission(societyId: number, submissionId: number, reason: string) {
  return apiRequest(`/admin/societies/${societyId}/submissions/${submissionId}/reject`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });
}

export function importBankStatement(societyId: number, file: File) {
  const formData = new FormData();
  formData.append('file', file);
  return apiRequest<{
    import_id: number;
    source_type: string;
    document_type?: string;
    circular_proof_warning?: boolean;
    original_filename: string;
    total_rows_parsed: number;
    transactions_imported: number;
    duplicates_skipped: number;
    rows_skipped?: number;
    rows_failed: number;
    newly_matched_submissions: number;
    awaiting_confirmation?: boolean;
    ai_unavailable?: boolean;
    gemini_called?: boolean;
    gemini_status?: string;
    gemini_error_category?: string | null;
    gemini_model?: string | null;
    gemini_extracted_rows?: number;
    import_status: string;
    warnings: string[];
  }>(`/admin/societies/${societyId}/bank-statements/import`, {
    method: 'POST',
    body: formData,
  });
}

export function confirmBankImport(
  societyId: number,
  importId: number,
  opts?: { acknowledge_receipt_credit?: boolean; acknowledge_circular_proof?: boolean }
) {
  return apiRequest<{
    import_id: number;
    confirmed: boolean;
    newly_matched_submissions: number;
    warnings: string[];
  }>(`/admin/societies/${societyId}/bank-statements/${importId}/confirm`, {
    method: 'POST',
    body: JSON.stringify(opts ?? {}),
  });
}

export function updateBankTransaction(
  societyId: number,
  txId: number,
  payload: { raw_utr?: string; amount?: number; transaction_date?: string; payer_name?: string }
) {
  return apiRequest<BankTransactionRecord>(`/admin/societies/${societyId}/bank-transactions/${txId}`, {
    method: 'PATCH',
    body: JSON.stringify(payload),
  });
}

export function deleteBankTransaction(societyId: number, txId: number) {
  return apiRequest<{ deleted: boolean; id: number; import_id: number | null }>(
    `/admin/societies/${societyId}/bank-transactions/${txId}`,
    { method: 'DELETE' }
  );
}

export function fetchBankStatements(societyId: number, page = 1, pageSize = 10): Promise<PaginatedResult<BankImportRecord>> {
  return apiRequest<PaginatedResult<BankImportRecord>>(
    `/admin/societies/${societyId}/bank-statements?page=${page}&page_size=${pageSize}`
  );
}

export function fetchBankTransactions(
  societyId: number,
  opts: { isConsumed?: boolean; isConfirmed?: boolean; page?: number; pageSize?: number } = {}
): Promise<PaginatedResult<BankTransactionRecord>> {
  const params = new URLSearchParams({
    page: String(opts.page ?? 1),
    page_size: String(opts.pageSize ?? 50),
  });
  if (opts.isConsumed !== undefined) params.set('is_consumed', String(opts.isConsumed));
  if (opts.isConfirmed !== undefined) params.set('is_confirmed', String(opts.isConfirmed));
  return apiRequest<PaginatedResult<BankTransactionRecord>>(
    `/admin/societies/${societyId}/bank-transactions?${params.toString()}`
  );
}

export function fetchAdminLedger(societyId: number, page = 1, pageSize = 50): Promise<PaginatedResult<LedgerRecord>> {
  return apiRequest<PaginatedResult<LedgerRecord>>(
    `/admin/societies/${societyId}/ledger?page=${page}&page_size=${pageSize}`
  );
}

export function fetchAdminDecisions(societyId: number, page = 1, pageSize = 20): Promise<PaginatedResult<DecisionRecord>> {
  return apiRequest<PaginatedResult<DecisionRecord>>(
    `/admin/societies/${societyId}/decisions?page=${page}&page_size=${pageSize}`
  );
}

export function fetchAdminAuditLogs(societyId: number, page = 1, pageSize = 20): Promise<PaginatedResult<AuditLogRecord>> {
  return apiRequest<PaginatedResult<AuditLogRecord>>(
    `/admin/societies/${societyId}/audit-logs?page=${page}&page_size=${pageSize}`
  );
}

export function fetchAdminInvoices(
  societyId: number,
  opts: { billingPeriod?: string; status?: string; flatId?: number; page?: number; pageSize?: number } = {}
): Promise<PaginatedResult<InvoiceRecord>> {
  const params = new URLSearchParams({
    page: String(opts.page ?? 1),
    page_size: String(opts.pageSize ?? 50),
  });
  if (opts.billingPeriod) params.set('billing_period', opts.billingPeriod);
  if (opts.status) params.set('status', opts.status);
  if (opts.flatId !== undefined) params.set('flat_id', String(opts.flatId));
  return apiRequest<PaginatedResult<InvoiceRecord>>(
    `/admin/societies/${societyId}/invoices?${params.toString()}`
  );
}

export function manualSettleInvoice(
  societyId: number,
  invoiceId: number,
  payload: {
    amount: number;
    payment_method: string;
    reference_number: string;
    reason: string;
    idempotency_key?: string;
  }
) {
  return apiRequest(`/admin/societies/${societyId}/invoices/${invoiceId}/settle`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function previewBill(
  societyId: number,
  payload: {
    title: string;
    category: string;
    amount: number;
    due_date: string;
    applicability: 'single_flat' | 'all_active_flats';
    flat_id?: number;
  }
) {
  return apiRequest<{
    title: string;
    category: string;
    amount_per_flat: number;
    due_date: string;
    applicability: string;
    affected_flats_count: number;
    total_amount: number;
    flats: Array<{ flat_id: number; unit_number: string; building_name?: string }>;
  }>(`/admin/societies/${societyId}/bills/preview`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function createBill(
  societyId: number,
  payload: {
    title: string;
    category: string;
    description?: string;
    amount: number;
    due_date: string;
    applicability: 'single_flat' | 'all_active_flats';
    flat_id?: number;
    idempotency_key: string;
  }
) {
  return apiRequest<{
    bill_batch_id: number;
    billing_period: string;
    title: string;
    category: string;
    amount_per_flat: number;
    total_amount: number;
    flats_billed_count: number;
  }>(`/admin/societies/${societyId}/bills`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function previewReminder(
  societyId: number,
  payload: { flat_id: number; invoice_ids: number[]; message?: string }
) {
  return apiRequest<{
    flat_id: number;
    unit_number: string;
    society_name: string;
    resident_name: string;
    resident_has_email: boolean;
    recipient_masked_email: string | null;
    invoices: Array<{
      id: number;
      billing_period: string;
      title?: string | null;
      category?: string;
      due_date: string;
      balance_amount: number;
    }>;
    total_balance: number;
    message_preview: string;
    email_provider_configured: boolean;
  }>(`/admin/societies/${societyId}/reminders/preview`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function sendReminder(
  societyId: number,
  payload: { flat_id: number; invoice_ids: number[]; message?: string }
) {
  return apiRequest<{
    reminder_id: number;
    status: string;
    flat_id: number;
    unit_number: string;
    invoice_count: number;
    total_balance: number;
  }>(`/admin/societies/${societyId}/reminders`, {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function fetchAdminJoinRequests(societyId: number): Promise<JoinRequestItem[]> {
  return apiRequest<JoinRequestItem[]>(`/admin/societies/${societyId}/join-requests`);
}

export function fetchAdminMemberships(societyId: number): Promise<MembershipListItem[]> {
  return apiRequest<MembershipListItem[]>(`/admin/societies/${societyId}/memberships`);
}

export function approveJoinRequest(societyId: number, membershipId: number) {
  return apiRequest(`/admin/societies/${societyId}/memberships/${membershipId}/approve`, { method: 'POST' });
}

export function rejectJoinRequest(societyId: number, membershipId: number) {
  return apiRequest(`/admin/societies/${societyId}/memberships/${membershipId}/reject`, { method: 'POST' });
}

export function assignTreasurer(societyId: number, membershipId: number) {
  return apiRequest(`/admin/societies/${societyId}/memberships/${membershipId}/treasurer`, { method: 'POST' });
}

export function generateMonthlyInvoices(
  societyId: number,
  payload: { billing_period: string; due_date: string; description?: string }
) {
  return apiRequest<{ billing_period: string; created_count: number; skipped_existing_count: number }>(
    `/admin/societies/${societyId}/invoices/generate`,
    { method: 'POST', body: JSON.stringify(payload) }
  );
}

// --- Notifications ---

export function fetchNotifications(isRead?: boolean, page = 1, pageSize = 15): Promise<PaginatedResult<NotificationRecord>> {
  const params = new URLSearchParams({ page: String(page), page_size: String(pageSize) });
  if (isRead !== undefined) params.set('is_read', String(isRead));
  return apiRequest<PaginatedResult<NotificationRecord>>(`/notifications?${params.toString()}`);
}

export function markNotificationRead(notificationId: number) {
  return apiRequest(`/notifications/${notificationId}/read`, { method: 'PATCH' });
}

export function markAllNotificationsRead() {
  return apiRequest('/notifications/read-all', { method: 'POST' });
}

// --- Invitation-Gated Society Registration ---

export function validateSocietyInvitation(token: string) {
  return apiRequest<{ valid: boolean; expires_at: string; society_name_hint?: string | null }>(
    `/public/society-registration/validate?token=${encodeURIComponent(token)}`,
    {},
    { auth: false }
  );
}

export function registerSocietyWithInvitation(payload: {
  token: string;
  society_name: string;
  society_slug: string;
  registration_number?: string;
  address?: string;
  upi_id?: string;
  buildings: Array<{
    name: string;
    flats: Array<{ unit_number: string; monthly_maintenance: number }>;
  }>;
  admin_name: string;
  admin_email: string;
  admin_password: string;
}) {
  return apiRequest<{
    society_id: number;
    society_slug: string;
    admin_user_id: number;
    buildings_count: number;
    flats_count: number;
    email_verification_required: boolean;
    verification_otp_sent: boolean;
  }>(
    '/public/society-registration/register',
    { method: 'POST', body: JSON.stringify(payload) },
    { auth: false }
  );
}

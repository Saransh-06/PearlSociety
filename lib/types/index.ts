// PEARL SOCIETY — TYPE DEFINITIONS
// "Smart Society. Seamless Payments."

export type UserRole = 'resident' | 'admin' | 'treasurer';

export type SubmissionStatus =
  | 'received'
  | 'processing'
  | 'pending_verification'
  | 'pending_review'
  | 'verified'
  | 'duplicate'
  | 'rejected'
  | 'failed';

export type InvoiceStatus = 'unpaid' | 'partially_paid' | 'paid' | 'overdue';

export interface Society {
  id: string;
  name: string;
  registration_number?: string;
  upi_id: string;
  bank_name?: string;
  bank_account_number?: string;
  bank_ifsc?: string;
  created_at: string;
}

export interface Flat {
  id: string;
  society_id: string;
  wing: string;
  flat_number: string;
  monthly_maintenance: number;
  current_outstanding_balance: number;
  created_at: string;
}

export interface Profile {
  id: string;
  society_id: string;
  flat_id?: string;
  full_name: string;
  email: string;
  phone?: string;
  role: UserRole;
  created_at: string;
}

export interface Invoice {
  id: string;
  society_id: string;
  flat_id: string;
  month: string;
  due_date: string;
  total_amount: number;
  paid_amount: number;
  balance_amount: number;
  status: InvoiceStatus;
  created_at: string;
}

export interface BankTransaction {
  id: string;
  society_id: string;
  utr: string;
  amount: number;
  transaction_date: string;
  transaction_time?: string;
  payer_name?: string;
  payer_account_or_vpa?: string;
  raw_narration?: string;
  is_credited: boolean;
  credited_at?: string;
  credited_submission_id?: string;
  source: 'csv_import' | 'direct_feed' | 'demo';
  created_at: string;
}

export interface AIConfidence {
  amount: number;
  utr: number;
  date: number;
  recipient: number;
  payer?: number;
}

export interface AIExtractionResult {
  amount: number | null;
  utr: string | null;
  transaction_date: string | null;
  transaction_time?: string | null;
  recipient: string | null;
  payer_name: string | null;
  displayed_status: string | null;
  confidence: AIConfidence;
  missing_fields: string[];
  raw_text?: string;
}

export interface PaymentSubmission {
  id: string;
  society_id: string;
  flat_id: string;
  user_id: string;
  screenshot_url: string;
  screenshot_hash: string;
  extracted_amount: number | null;
  extracted_utr: string | null;
  extracted_date: string | null;
  extracted_time: string | null;
  extracted_recipient: string | null;
  extracted_payer: string | null;
  displayed_status: string | null;
  ai_confidence: AIConfidence | null;
  ai_raw_response: any;
  status: SubmissionStatus;
  review_notes?: string;
  reconciled_bank_transaction_id?: string;
  created_at: string;
  updated_at: string;
}

export interface LedgerEntry {
  id: string;
  society_id: string;
  flat_id: string;
  submission_id: string;
  bank_transaction_id: string;
  invoice_id?: string;
  amount_paid: number;
  utr: string;
  payment_date: string;
  verification_method: 'automatic_gemini_reconciled' | 'admin_manual_verified';
  posted_at: string;
}

export interface AuditLog {
  id: string;
  society_id: string;
  action: string;
  entity_type: string;
  entity_id: string;
  actor_id?: string;
  details: Record<string, any>;
  created_at: string;
}

export interface ValidationResult {
  valid: boolean;
  requires_review: boolean;
  errors: string[];
  missing_fields: string[];
}

export interface DuplicateCheckResult {
  is_duplicate: boolean;
  reason?: string;
  status?: SubmissionStatus;
  existing_submission_id?: string;
  existing_utr?: string;
}

export interface ReconciliationResult {
  matched: boolean;
  status: SubmissionStatus;
  decision_case: string;
  reason: string;
  bank_transaction?: BankTransaction;
}

export interface LedgerPostingResult {
  success: boolean;
  ledger_id?: string;
  status: SubmissionStatus;
  message: string;
  invoice?: Invoice;
  remaining_balance?: number;
  error?: string;
}

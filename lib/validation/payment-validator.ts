// PEARL SOCIETY — PHASE 3: EXTRACTION VALIDATION ENGINE
// "Smart Society. Seamless Payments."
// lib/validation/payment-validator.ts

import type { AIExtractionResult, ValidationResult } from '@/lib/types';

export function validateExtraction(extraction: AIExtractionResult): ValidationResult {
  const errors: string[] = [];
  const missing_fields: string[] = [];
  let requires_review = false;

  // 1. Amount validation: numeric, greater than zero, reasonable boundary
  if (extraction.amount === null || extraction.amount === undefined) {
    missing_fields.push('amount');
    errors.push('Transaction amount could not be read from screenshot');
    requires_review = true;
  } else if (typeof extraction.amount !== 'number' || isNaN(extraction.amount) || extraction.amount <= 0) {
    errors.push(`Invalid payment amount: ${extraction.amount}. Amount must be greater than zero.`);
    requires_review = true;
  } else if (extraction.amount > 500000) {
    // Flag unusually high maintenance payment for human review
    errors.push(`Amount ₹${extraction.amount} exceeds automated threshold (₹500,000). Requires admin review.`);
    requires_review = true;
  }

  // 2. UTR validation: must be present and valid format
  if (!extraction.utr || extraction.utr.trim().length === 0) {
    missing_fields.push('utr');
    errors.push('UTR / Transaction reference number is missing or unreadable');
    requires_review = true;
  } else {
    const cleanUtr = extraction.utr.trim();
    // UPI UTRs in India are typically 12-digit numeric or alphanumeric (e.g., TXN12345678, 432109876543)
    if (cleanUtr.length < 6 || cleanUtr.length > 32) {
      errors.push(`Suspicious UTR length (${cleanUtr.length} chars). Valid range: 6-32.`);
      requires_review = true;
    }
  }

  // 3. Transaction date validation
  if (!extraction.transaction_date) {
    missing_fields.push('transaction_date');
    errors.push('Transaction date is missing or unreadable');
    requires_review = true;
  } else {
    const parsedDate = new Date(extraction.transaction_date);
    if (isNaN(parsedDate.getTime())) {
      errors.push(`Invalid transaction date format: ${extraction.transaction_date}`);
      requires_review = true;
    } else {
      // Must not be in future (allowing 1 day for timezone drift)
      const maxFutureDate = new Date(Date.now() + 24 * 60 * 60 * 1000);
      if (parsedDate > maxFutureDate) {
        errors.push(`Transaction date ${extraction.transaction_date} is in the future.`);
        requires_review = true;
      }
      // Must not be older than 90 days for current maintenance billing
      const oldestDate = new Date(Date.now() - 90 * 24 * 60 * 60 * 1000);
      if (parsedDate < oldestDate) {
        errors.push(`Transaction date ${extraction.transaction_date} is older than 90 days.`);
        requires_review = true;
      }
    }
  }

  // 4. Recipient validation
  if (!extraction.recipient || extraction.recipient.trim().length === 0) {
    missing_fields.push('recipient');
    errors.push('Recipient name / UPI ID is not clearly visible');
    requires_review = true;
  }

  // 5. Check AI confidence thresholds
  if (extraction.confidence) {
    if (extraction.confidence.amount < 0.70) {
      errors.push(`Low confidence on amount (${Math.round(extraction.confidence.amount * 100)}%).`);
      requires_review = true;
    }
    if (extraction.confidence.utr < 0.70) {
      errors.push(`Low confidence on UTR (${Math.round(extraction.confidence.utr * 100)}%).`);
      requires_review = true;
    }
  }

  const valid = errors.length === 0 && missing_fields.length === 0;

  return {
    valid,
    requires_review: !valid || requires_review,
    errors,
    missing_fields,
  };
}

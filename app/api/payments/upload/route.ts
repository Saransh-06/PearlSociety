// PEARL SOCIETY — PHASE 1: SCREENSHOT UPLOAD & RECONCILIATION API
// "Smart Society. Seamless Payments."
// POST /api/payments/upload

import { NextRequest, NextResponse } from 'next/server';
import crypto from 'crypto';
import fs from 'fs';
import path from 'path';
import { mockDb, supabaseAdmin } from '@/lib/db';
import type { PaymentSubmission } from '@/lib/types';
import { extractPaymentDetailsFromImage } from '@/lib/ai/payment-extractor';
import { validateExtraction } from '@/lib/validation/payment-validator';
import { checkForDuplicates, computeImageSha256 } from '@/lib/payments/duplicate-detector';
import { reconcileScreenshotWithBank } from '@/lib/payments/reconciliation-engine';
import { postPaymentToLedger } from '@/lib/payments/ledger-service';

export const dynamic = 'force-dynamic';

const ALLOWED_MIME_TYPES = ['image/png', 'image/jpeg', 'image/jpg', 'image/webp'];
const MAX_FILE_SIZE = 5 * 1024 * 1024; // 5 MB

/**
 * Resolves authenticated resident identity from Supabase Auth or demo session
 */
async function authenticateUser(req: NextRequest) {
  const authHeader = req.headers.get('authorization');

  if (supabaseAdmin && authHeader && authHeader.startsWith('Bearer ')) {
    const token = authHeader.replace('Bearer ', '');
    const { data: { user }, error } = await supabaseAdmin.auth.getUser(token);
    if (!error && user) {
      const { data: profile } = await supabaseAdmin
        .from('profiles')
        .select('*')
        .eq('id', user.id)
        .single();

      if (profile && profile.society_id && profile.flat_id) {
        return profile;
      }
    }
  }

  // Trusted demo resident: Rahul Sharma (Flat A-402, Pearl Society)
  return mockDb.profiles.find((p) => p.role === 'resident') || null;
}

export async function POST(req: NextRequest) {
  try {
    // 1. Authenticate Resident
    const resident = await authenticateUser(req);
    if (!resident || !resident.flat_id) {
      return NextResponse.json(
        { success: false, error: 'Unauthorized: Resident account or registered flat not found' },
        { status: 401 }
      );
    }

    // 2. Parse Multipart Form Data
    const formData = await req.formData();
    const file = formData.get('file') as File | null;
    const hintText = (formData.get('hint_text') as string) || undefined;

    if (!file) {
      return NextResponse.json(
        { success: false, error: 'No screenshot file provided in request' },
        { status: 400 }
      );
    }

    // 3. Validate MIME Type & Size
    if (!ALLOWED_MIME_TYPES.includes(file.type)) {
      return NextResponse.json(
        {
          success: false,
          error: `Unsupported file format: ${file.type}. Allowed: PNG, JPEG, WEBP.`,
        },
        { status: 400 }
      );
    }

    if (file.size > MAX_FILE_SIZE) {
      return NextResponse.json(
        {
          success: false,
          error: `File size ${(file.size / 1024 / 1024).toFixed(2)}MB exceeds maximum 5MB limit.`,
        },
        { status: 400 }
      );
    }

    // 4. Read File Buffer & Compute SHA-256 Hash
    const arrayBuffer = await file.arrayBuffer();
    const fileBuffer = Buffer.from(arrayBuffer);
    const screenshotHash = computeImageSha256(fileBuffer);

    // 5. Check Image Duplication before proceeding
    const earlyDupCheck = await checkForDuplicates({
      society_id: resident.society_id,
      screenshot_hash: screenshotHash,
    });

    if (earlyDupCheck.is_duplicate) {
      return NextResponse.json(
        {
          success: false,
          is_duplicate: true,
          status: 'duplicate',
          error: earlyDupCheck.reason,
        },
        { status: 409 }
      );
    }

    // 6. Store File (Supabase Storage bucket or local fallback)
    const fileExt = file.name.split('.').pop() || 'png';
    const uniqueFilename = `${crypto.randomUUID()}.${fileExt}`;
    const storagePath = `${resident.society_id}/${resident.id}/${uniqueFilename}`;
    let screenshotUrl = `/uploads/${storagePath}`;

    if (supabaseAdmin) {
      // Primary bucket: Member 2's payment_proofs, with payment-screenshots fallback
      let uploaded = false;
      for (const bucketName of ['payment_proofs', 'payment-screenshots']) {
        const { data: uploadData, error: uploadError } = await supabaseAdmin.storage
          .from(bucketName)
          .upload(storagePath, fileBuffer, {
            contentType: file.type,
            upsert: false,
          });

        if (!uploadError && uploadData) {
          const { data: urlData } = supabaseAdmin.storage
            .from(bucketName)
            .getPublicUrl(storagePath);
          screenshotUrl = urlData.publicUrl;
          uploaded = true;
          break;
        }
      }

      if (!uploaded) {
        // Fallback to local storage if bucket is pending creation
        const localDir = path.join(process.cwd(), 'public', 'uploads', resident.society_id, resident.id);
        fs.mkdirSync(localDir, { recursive: true });
        fs.writeFileSync(path.join(localDir, uniqueFilename), fileBuffer);
        screenshotUrl = `/uploads/${resident.society_id}/${resident.id}/${uniqueFilename}`;
      }
    } else {
      // Local fallback storage
      const localDir = path.join(process.cwd(), 'public', 'uploads', resident.society_id, resident.id);
      fs.mkdirSync(localDir, { recursive: true });
      fs.writeFileSync(path.join(localDir, uniqueFilename), fileBuffer);
      screenshotUrl = `/uploads/${resident.society_id}/${resident.id}/${uniqueFilename}`;
    }

    // 7. Create Submission Record with status 'received'
    const submissionId = crypto.randomUUID();
    const nowIso = new Date().toISOString();

    const submissionRecord: PaymentSubmission = {
      id: submissionId,
      society_id: resident.society_id,
      flat_id: resident.flat_id,
      user_id: resident.id,
      screenshot_url: screenshotUrl,
      screenshot_hash: screenshotHash,
      extracted_amount: null,
      extracted_utr: null,
      extracted_date: null,
      extracted_time: null,
      extracted_recipient: null,
      extracted_payer: null,
      displayed_status: null,
      ai_confidence: null,
      ai_raw_response: null,
      status: 'received',
      created_at: nowIso,
      updated_at: nowIso,
    };

    mockDb.payment_submissions.push(submissionRecord);

    // 8. EXECUTE END-TO-END PIPELINE:
    // A. AI EXTRACTION
    submissionRecord.status = 'processing';
    const extraction = await extractPaymentDetailsFromImage(fileBuffer, file.type, hintText);

    submissionRecord.extracted_amount = extraction.amount;
    submissionRecord.extracted_utr = extraction.utr;
    submissionRecord.extracted_date = extraction.transaction_date;
    submissionRecord.extracted_time = extraction.transaction_time || null;
    submissionRecord.extracted_recipient = extraction.recipient;
    submissionRecord.extracted_payer = extraction.payer_name || null;
    submissionRecord.displayed_status = extraction.displayed_status || null;
    submissionRecord.ai_confidence = extraction.confidence;
    submissionRecord.ai_raw_response = extraction;

    // B. VALIDATION
    const validation = validateExtraction(extraction);
    if (!validation.valid) {
      submissionRecord.status = 'pending_review';
      submissionRecord.review_notes = validation.errors.join('; ');
      return NextResponse.json({
        success: true,
        submission_id: submissionId,
        status: submissionRecord.status,
        message: 'Screenshot uploaded. Information flagged for society admin review.',
        extraction,
        validation,
      });
    }

    // C. DUPLICATE UTR CHECK
    const utrDupCheck = await checkForDuplicates({
      society_id: resident.society_id,
      utr: extraction.utr,
      exclude_submission_id: submissionId,
    });

    if (utrDupCheck.is_duplicate) {
      submissionRecord.status = 'duplicate';
      submissionRecord.review_notes = utrDupCheck.reason;
      return NextResponse.json(
        {
          success: false,
          is_duplicate: true,
          submission_id: submissionId,
          status: 'duplicate',
          error: utrDupCheck.reason,
          extraction,
        },
        { status: 409 }
      );
    }

    // D. BANK RECONCILIATION
    const reconResult = await reconcileScreenshotWithBank({
      society_id: resident.society_id,
      extracted_amount: extraction.amount,
      extracted_utr: extraction.utr,
      extracted_date: extraction.transaction_date,
      extracted_recipient: extraction.recipient,
    });

    if (!reconResult.matched || !reconResult.bank_transaction) {
      submissionRecord.status = reconResult.status;
      submissionRecord.review_notes = reconResult.reason;
      return NextResponse.json({
        success: true,
        submission_id: submissionId,
        status: submissionRecord.status,
        message: reconResult.reason,
        extraction,
        reconciliation: reconResult,
      });
    }

    // E. ATOMIC LEDGER UPDATE & INVOICE CREDIT
    const ledgerResult = await postPaymentToLedger({
      submission_id: submissionId,
      bank_transaction_id: reconResult.bank_transaction.id,
      actor_id: resident.id,
      verification_method: 'automatic_gemini_reconciled',
    });

    return NextResponse.json({
      success: true,
      submission_id: submissionId,
      status: 'verified',
      message: 'Screenshot verified against society bank account and credited to maintenance ledger!',
      extraction,
      reconciliation: reconResult,
      ledger: ledgerResult,
    });
  } catch (error: any) {
    console.error('Screenshot upload error:', error);
    return NextResponse.json(
      { success: false, error: error.message || 'Internal server error processing screenshot' },
      { status: 500 }
    );
  }
}

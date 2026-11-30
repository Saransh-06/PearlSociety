package in.pearlsociety.payment;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.payment.PaymentDtos.ApproveSubmissionRequest;
import in.pearlsociety.payment.PaymentDtos.RejectSubmissionRequest;
import in.pearlsociety.payment.PaymentSubmissionService.ProofDownload;
import in.pearlsociety.payment.PaymentSubmissionService.UploadOutcome;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

    private final PaymentSubmissionService paymentService;

    public PaymentController(PaymentSubmissionService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping(value = "/resident/societies/{societyId}/payments/submissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<?>> uploadSubmission(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "flat_id", required = false) Long flatId,
            @RequestParam(value = "hint_text", required = false) String hintText,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        UploadOutcome outcome = paymentService.uploadSubmission(
                userId, societyId, flatId, file, hintText, idempotencyKey,
                request.getHeader("X-Request-Id"), request.getRemoteAddr());
        HttpStatus status = outcome.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(outcome.body(), request.getHeader("X-Request-Id")));
    }

    @GetMapping("/resident/societies/{societyId}/payments/submissions")
    public ApiResponse<?> listResidentSubmissions(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listResidentSubmissions(userId, societyId, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/resident/societies/{societyId}/payments/submissions/{submissionId}")
    public ApiResponse<?> getResidentSubmission(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long submissionId,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.getResidentSubmission(userId, societyId, submissionId),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/resident/societies/{societyId}/ledger")
    public ApiResponse<?> listResidentLedger(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listResidentLedger(userId, societyId, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/resident/societies/{societyId}/society-ledger")
    public ApiResponse<?> listResidentSocietyLedger(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listResidentSocietyLedger(userId, societyId, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/societies/{societyId}/payments/submissions/{submissionId}/proof")
    public ResponseEntity<byte[]> downloadProof(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long submissionId) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        ProofDownload dl = paymentService.loadProofForAuthorizedUser(userId, societyId, submissionId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(dl.mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + dl.filename() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(dl.content());
    }

    @GetMapping("/admin/societies/{societyId}/submissions")
    public ApiResponse<?> listAdminSubmissions(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long flat_id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listAdminSubmissions(actorId, societyId, status, flat_id, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/submissions/{submissionId}")
    public ApiResponse<?> getAdminSubmission(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long submissionId,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.getAdminSubmission(actorId, societyId, submissionId),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/submissions/{submissionId}/approve")
    public ApiResponse<?> approveSubmission(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long submissionId,
            @Valid @RequestBody(required = false) ApproveSubmissionRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.approveSubmission(
                actorId, societyId, submissionId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/submissions/{submissionId}/reject")
    public ApiResponse<?> rejectSubmission(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long submissionId,
            @Valid @RequestBody RejectSubmissionRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.rejectSubmission(
                actorId, societyId, submissionId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/ledger")
    public ApiResponse<?> listAdminLedger(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(required = false) Long flat_id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listAdminLedger(actorId, societyId, flat_id, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/decisions")
    public ApiResponse<?> listDecisions(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(required = false) String decision,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listDecisions(actorId, societyId, decision, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/approval-requests")
    public ApiResponse<?> listApprovalRequests(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "pending") String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listApprovalRequests(actorId, societyId, status, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/approval-requests/{requestId}/approve")
    public ApiResponse<?> approveApprovalRequest(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long requestId,
            @Valid @RequestBody(required = false) ApproveSubmissionRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.approveApprovalRequest(
                actorId, societyId, requestId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/approval-requests/{requestId}/reject")
    public ApiResponse<?> rejectApprovalRequest(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long requestId,
            @Valid @RequestBody RejectSubmissionRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.rejectApprovalRequest(
                actorId, societyId, requestId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/ai-proposals")
    public ApiResponse<?> listAiProposals(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(required = false) String validation_status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listAiProposals(actorId, societyId, validation_status, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/audit-logs")
    public ApiResponse<?> listAuditLogs(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(paymentService.listAuditLogs(actorId, societyId, page, page_size),
                request.getHeader("X-Request-Id"));
    }
}

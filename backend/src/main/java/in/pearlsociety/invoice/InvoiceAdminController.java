package in.pearlsociety.invoice;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.invoice.InvoiceDtos.CreateInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/societies/{societyId}")
public class InvoiceAdminController {
    private final InvoiceService invoiceService;

    public InvoiceAdminController(InvoiceService invoiceService) {
        this.invoiceService = invoiceService;
    }

    @PostMapping("/invoices")
    public ResponseEntity<ApiResponse<?>> createInvoice(Authentication auth, @PathVariable long societyId,
                                                        @Valid @RequestBody CreateInvoiceRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(invoiceService.createInvoice(actorId, societyId, body,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id")));
    }

    @PostMapping("/invoices/generate")
    public ApiResponse<?> generateMonthly(Authentication auth, @PathVariable long societyId,
                                          @Valid @RequestBody GenerateInvoicesRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.generateMonthlyInvoices(actorId, societyId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }

    @GetMapping("/invoices")
    public ApiResponse<?> listInvoices(Authentication auth, @PathVariable long societyId,
                                       @RequestParam(required = false) String billing_period,
                                       @RequestParam(required = false) String status,
                                       @RequestParam(required = false) Long flat_id,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "20") int page_size,
                                       HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.listAdminInvoices(actorId, societyId, billing_period, status, flat_id, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/dashboard")
    public ApiResponse<?> dashboard(Authentication auth, @PathVariable long societyId,
                                    @RequestParam(required = false) String billing_period,
                                    HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getAdminDashboard(actorId, societyId, billing_period),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/flats/summary")
    public ApiResponse<?> flatsSummary(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getAdminFlatsSummary(actorId, societyId), request.getHeader("X-Request-Id"));
    }
}

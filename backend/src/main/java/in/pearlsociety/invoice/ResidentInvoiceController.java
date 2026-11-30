package in.pearlsociety.invoice;

import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/resident/societies/{societyId}")
public class ResidentInvoiceController {
    private final InvoiceService invoiceService;

    public ResidentInvoiceController(InvoiceService invoiceService) {
        this.invoiceService = invoiceService;
    }

    @GetMapping("/dashboard")
    public ApiResponse<?> dashboard(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getResidentDashboard(userId, societyId), request.getHeader("X-Request-Id"));
    }

    @GetMapping("/invoices")
    public ApiResponse<?> invoices(Authentication auth, @PathVariable long societyId,
                                   @RequestParam(required = false) Long flat_id,
                                   HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getResidentInvoices(userId, societyId, flat_id), request.getHeader("X-Request-Id"));
    }
}

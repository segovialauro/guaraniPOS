package com.guarani.pos.budget.service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.auth.model.User;
import com.guarani.pos.auth.repository.UserRepository;
import com.guarani.pos.budget.dto.BudgetCreateRequest;
import com.guarani.pos.budget.dto.BudgetDetailResponse;
import com.guarani.pos.budget.dto.BudgetItemRequest;
import com.guarani.pos.budget.dto.BudgetResponse;
import com.guarani.pos.budget.dto.CheckoutPayment;
import java.util.UUID;
import com.guarani.pos.budget.model.Budget;
import com.guarani.pos.budget.model.BudgetDetail;
import com.guarani.pos.budget.repository.BudgetRepository;
import com.guarani.pos.company.model.Company;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.customer.model.Customer;
import com.guarani.pos.customer.repository.CustomerRepository;
import com.guarani.pos.product.model.Product;
import com.guarani.pos.product.repository.ProductRepository;
import com.guarani.pos.sale.dto.SaleCreateRequest;
import com.guarani.pos.sale.dto.SaleItemRequest;
import com.guarani.pos.sale.dto.SalePaymentRequest;
import com.guarani.pos.sale.dto.SaleResponse;
import com.guarani.pos.sale.model.Sale;
import com.guarani.pos.sale.repository.SaleRepository;
import com.guarani.pos.sale.service.SaleService;

@Service
public class BudgetService {

    private final BudgetRepository budgetRepository;
    private final ProductRepository productRepository;
    private final CustomerRepository customerRepository;
    private final CompanyRepository companyRepository;
    private final UserRepository userRepository;
    private final SaleService saleService;
    private final SaleRepository saleRepository;

    public BudgetService(BudgetRepository budgetRepository,
                         ProductRepository productRepository,
                         CustomerRepository customerRepository,
                         CompanyRepository companyRepository,
                         UserRepository userRepository,
                         SaleService saleService,
                         SaleRepository saleRepository) {
        this.budgetRepository = budgetRepository;
        this.productRepository = productRepository;
        this.customerRepository = customerRepository;
        this.companyRepository = companyRepository;
        this.userRepository = userRepository;
        this.saleService = saleService;
        this.saleRepository = saleRepository;
    }

    @Transactional(readOnly = true)
    public List<BudgetResponse> findRecent(Long companyId, Long sellerId) {
        var recent = sellerId == null ? budgetRepository.findTop20ByCompanyIdOrderByFechaDesc(companyId)
                : budgetRepository.findTop20ByCompanyIdAndCreatedByIdOrderByFechaDesc(companyId, sellerId);
        return recent.stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public BudgetResponse create(Long companyId, Long userId, BudgetCreateRequest request) {
        companyRepository.lockForOperations(companyId);
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Empresa no encontrada."));

        User user = userRepository.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));
        if ("VENDEDOR".equals(user.getRoleCode()) &&
                ((request.globalDiscountAmount() != null && request.globalDiscountAmount().signum() != 0)
                || request.items().stream().anyMatch(i -> i.discountAmount() != null && i.discountAmount().signum() != 0))) {
            throw new com.guarani.pos.shared.exception.ForbiddenOperationException("El vendedor no puede aplicar descuentos manuales.");
        }

        Customer customer = null;
        if (request.customerId() != null) {
            customer = customerRepository.findByIdAndCompanyId(request.customerId(), companyId)
                    .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado."));
        }

        Budget budget = new Budget();
        budget.setCompany(company);
        budget.setCustomer(customer);
        budget.setCreatedBy(user);
        budget.setEstado("PENDIENTE");
        budget.setObservacion(request.observation());
        budget.setVigenciaHasta(request.validUntil());
        budget.setNumeroPresupuesto(generateBudgetNumber(companyId));

        BigDecimal subtotalBeforeDiscounts = BigDecimal.ZERO;
        BigDecimal lineDiscountTotal = BigDecimal.ZERO;

        for (BudgetItemRequest item : request.items()) {
            Product product = productRepository.findByIdAndCompanyId(item.productId(), companyId)
                    .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado: " + item.productId()));

            if (!product.isActivo()) {
                throw new IllegalArgumentException("El producto está inactivo: " + product.getNombre());
            }

            BigDecimal unitPrice = resolveBudgetUnitPrice(product, item.quantity());
            BigDecimal grossSubtotal = unitPrice.multiply(item.quantity()).setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal lineDiscount = sanitizeDiscountAmount(item.discountAmount(), grossSubtotal);
            BigDecimal subtotal = grossSubtotal.subtract(lineDiscount);

            BudgetDetail detail = new BudgetDetail();
            detail.setProduct(product);
            detail.setProductoCodigo(product.getCodigo());
            detail.setProductoNombre(product.getNombre());
            detail.setCantidad(item.quantity());
            detail.setPrecioUnitario(unitPrice);
            detail.setGrossSubtotal(grossSubtotal);
            detail.setDiscountAmount(lineDiscount);
            detail.setSubtotal(subtotal);

            budget.addDetail(detail);
            subtotalBeforeDiscounts = subtotalBeforeDiscounts.add(grossSubtotal);
            lineDiscountTotal = lineDiscountTotal.add(lineDiscount);
        }

        BigDecimal globalDiscountAmount = sanitizeDiscountAmount(
                request.globalDiscountAmount(),
                subtotalBeforeDiscounts.subtract(lineDiscountTotal)
        );
        BigDecimal total = subtotalBeforeDiscounts
                .subtract(lineDiscountTotal)
                .subtract(globalDiscountAmount);

        budget.setSubtotalBeforeDiscounts(subtotalBeforeDiscounts);
        budget.setGlobalDiscountAmount(globalDiscountAmount);
        budget.setDiscountTotal(lineDiscountTotal.add(globalDiscountAmount));
        budget.setTotal(total);

        Budget saved = budgetRepository.save(budget);
        return toResponse(saved);
    }

    private String generateBudgetNumber(Long companyId) {
        long next = budgetRepository.countByCompanyId(companyId) + 1;
        String period = YearMonth.now().toString().replace("-", "");
        return "P-" + period + "-" + new DecimalFormat("000000").format(next);
    }

    private BudgetResponse toResponse(Budget budget) {
        return new BudgetResponse(
                budget.getId(),
                budget.getNumeroPresupuesto(),
                budget.getCreatedBy() == null ? null : budget.getCreatedBy().getFullName(),
                budget.getDispatchId(),
                budget.getFecha(),
                budget.getVigenciaHasta(),
                budget.getCustomer() != null ? budget.getCustomer().getId() : null,
                budget.getCustomer() != null ? budget.getCustomer().getNombre() : null,
                budget.getEstado(),
                budget.getObservacion(),
                budget.getConvertedSale() != null ? budget.getConvertedSale().getId() : null,
                budget.getSubtotalBeforeDiscounts(),
                budget.getDiscountTotal(),
                budget.getGlobalDiscountAmount(),
                budget.getTotal(),
                budget.getDetails().stream()
                        .map(d -> new BudgetDetailResponse(
                                d.getProduct().getId(),
                                d.getProductoCodigo(),
                                d.getProductoNombre(),
                                d.getCantidad(),
                                d.getPrecioUnitario(),
                                d.getGrossSubtotal(),
                                d.getDiscountAmount(),
                                d.getSubtotal()
                        ))
                        .toList()
        );
    }
    
    @Transactional
    public BudgetResponse changeStatus(Long companyId, Long id, String status) {
        companyRepository.lockForOperations(companyId);
        Budget budget = budgetRepository.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Presupuesto no encontrado."));

        if (!List.of("PENDIENTE", "ENVIADO", "APROBADO", "RECHAZADO").contains(status)) {
            throw new IllegalArgumentException("Estado no permitido.");
        }

        if ("EN_CAJA".equals(budget.getEstado())) {
            throw new IllegalArgumentException("Primero retirá el pedido de caja.");
        }
        if ("CONVERTIDO".equalsIgnoreCase(budget.getEstado())) {
            throw new IllegalArgumentException("El presupuesto ya fue convertido.");
        }

        budget.setEstado(status);
        return toResponse(budgetRepository.save(budget));
    }
    
    @Transactional
    public Long convertToSale(Long companyId, Long userId, Long budgetId) {
        companyRepository.lockForOperations(companyId);
        Budget budget = budgetRepository.findByIdAndCompanyId(budgetId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Presupuesto no encontrado."));

        if (!List.of("PENDIENTE", "ENVIADO", "APROBADO").contains(budget.getEstado())) {
            throw new IllegalArgumentException("Solo se pueden convertir presupuestos pendientes, enviados o aprobados.");
        }

        if (budget.getVigenciaHasta() != null && budget.getVigenciaHasta().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("El presupuesto ya vencio y no puede convertirse en venta.");
        }

        SaleCreateRequest saleRequest = new SaleCreateRequest(
                budget.getCustomer() != null ? budget.getCustomer().getId() : null,
                "EFECTIVO",
                budget.getTotal(),
                budget.getGlobalDiscountAmount(),
                "Generada desde presupuesto " + budget.getNumeroPresupuesto(),
                List.of(new SalePaymentRequest("EFECTIVO", budget.getTotal(), "Presupuesto " + budget.getNumeroPresupuesto())),
                budget.getDetails().stream()
                        .map(detail -> new SaleItemRequest(
                                detail.getProduct().getId(),
                                detail.getCantidad(),
                                detail.getDiscountAmount()
                        ))
                        .toList()
        );

        SaleResponse savedSale = saleService.create(companyId, userId, saleRequest);
        Sale convertedSale = saleRepository.findByIdAndCompany_Id(savedSale.id(), companyId)
                .orElseThrow(() -> new IllegalArgumentException("Venta convertida no encontrada."));

        budget.setEstado("CONVERTIDO");
        budget.setConvertedSale(convertedSale);
        budgetRepository.save(budget);

        return savedSale.id();
    }

    @Transactional(readOnly = true)
    public List<BudgetResponse> pending(Long companyId, Long sellerId) {
        return budgetRepository.checkoutQueue(companyId, sellerId).stream().map(this::toResponse).toList();
    }

    private Budget lockedBudget(Long companyId, Long id, Long sellerId) {
        companyRepository.lockForOperations(companyId);
        return budgetRepository.findByIdAndCompanyId(id, companyId)
                .filter(b -> sellerId == null || (b.getCreatedBy() != null && sellerId.equals(b.getCreatedBy().getId())))
                .orElseThrow(() -> new IllegalArgumentException("Pedido no encontrado."));
    }

    private void checkDispatch(Budget budget, UUID dispatch) {
        if (!"EN_CAJA".equals(budget.getEstado()) || !dispatch.equals(budget.getDispatchId())) {
            throw new IllegalArgumentException("El pedido ya se cobró o fue retirado. Actualizá la lista.");
        }
    }

    private void validateOrder(Budget b) {
        if (b.getVigenciaHasta() != null && b.getVigenciaHasta().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("El presupuesto venció. Prepará uno nuevo.");
        }
        if (b.getCustomer() != null && !b.getCustomer().isActivo()) {
            throw new IllegalArgumentException("El cliente está inactivo.");
        }
        var ids = new java.util.HashSet<Long>();
        for (BudgetDetail d : b.getDetails()) {
            Product p = d.getProduct();
            if (!ids.add(p.getId())) throw new IllegalArgumentException("Agrupá cada producto en una sola línea.");
            if (!p.isActivo() || p.getStockActual().compareTo(d.getCantidad()) < 0) {
                throw new IllegalArgumentException("Producto inactivo o stock insuficiente: " + p.getNombre());
            }
            if (resolveBudgetUnitPrice(p, d.getCantidad()).compareTo(d.getPrecioUnitario()) != 0) {
                throw new IllegalArgumentException("Cambió el precio de " + p.getNombre() + ". Prepará otro presupuesto.");
            }
        }
    }

    @Transactional
    public BudgetResponse send(Long companyId, Long sellerId, Long id) {
        Budget b = lockedBudget(companyId, id, sellerId);
        if (!"PENDIENTE".equals(b.getEstado())) throw new IllegalArgumentException("El presupuesto ya no está pendiente.");
        validateOrder(b);
        b.sendToCheckout();
        return toResponse(b);
    }

    @Transactional
    public BudgetResponse withdraw(Long companyId, Long sellerId, Long id, UUID dispatch) {
        Budget b = lockedBudget(companyId, id, sellerId);
        checkDispatch(b, dispatch);
        b.withdraw();
        return toResponse(b);
    }

    @Transactional
    public SaleResponse collect(Long companyId, Long cashierId, Long id, UUID dispatch, CheckoutPayment payment) {
        Budget b = lockedBudget(companyId, id, null);
        checkDispatch(b, dispatch);
        validateOrder(b);
        if (payment.payments().stream().anyMatch(p -> p.amount() == null)) {
            throw new IllegalArgumentException("Falta el importe del cobro.");
        }
        // Only payment details come from the POS. The order remains authoritative.
        var request = new SaleCreateRequest(b.getCustomer() == null ? null : b.getCustomer().getId(),
                payment.payments().get(0).method(), payment.amountReceived(), b.getGlobalDiscountAmount(),
                "Pedido " + b.getNumeroPresupuesto(), payment.payments(),
                b.getDetails().stream().map(d -> new SaleItemRequest(d.getProduct().getId(),
                        d.getCantidad(), d.getDiscountAmount())).toList());
        var sale = saleService.create(companyId, cashierId, request);
        if (sale.total().compareTo(b.getTotal()) != 0) throw new IllegalArgumentException("El total del pedido cambió.");
        b.setConvertedSale(saleRepository.getReferenceById(sale.id()));
        b.recordCommission();
        b.setEstado("CONVERTIDO");
        return sale;
    }

    private BigDecimal resolveBudgetUnitPrice(Product product, BigDecimal quantity) {
        if (product.getPrecioVentaMayorista() != null
                && product.getCantidadMayoristaMinima() != null
                && quantity.compareTo(product.getCantidadMayoristaMinima()) >= 0) {
            return product.getPrecioVentaMayorista();
        }

        return product.getPrecioVenta();
    }

    private BigDecimal sanitizeDiscountAmount(BigDecimal discountAmount, BigDecimal maxAllowed) {
        if (discountAmount == null || discountAmount.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }

        if (discountAmount.compareTo(maxAllowed) > 0) {
            return maxAllowed;
        }

        return discountAmount;
    }


}

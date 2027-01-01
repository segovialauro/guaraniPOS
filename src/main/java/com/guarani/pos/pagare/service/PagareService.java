package com.guarani.pos.pagare.service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;

import com.guarani.pos.audit.ActionLog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.auth.model.User;
import com.guarani.pos.auth.repository.UserRepository;
import com.guarani.pos.cash.model.CashMovement;
import com.guarani.pos.cash.model.CashMovementType;
import com.guarani.pos.cash.model.CashSession;
import com.guarani.pos.cash.repository.CashMovementRepository;
import com.guarani.pos.cash.repository.CashSessionRepository;
import com.guarani.pos.company.model.Company;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.customer.model.Customer;
import com.guarani.pos.customer.repository.CustomerRepository;
import com.guarani.pos.pagare.dto.PagareCreateRequest;
import com.guarani.pos.pagare.dto.PagarePaymentRequest;
import com.guarani.pos.pagare.dto.PagarePaymentResponse;
import com.guarani.pos.pagare.dto.PagareResponse;
import com.guarani.pos.pagare.model.Pagare;
import com.guarani.pos.pagare.model.PagarePago;
import com.guarani.pos.pagare.repository.PagareRepository;
import com.guarani.pos.sale.model.Sale;

@Service
public class PagareService {
    private final ActionLog audit;

    private final PagareRepository pagareRepository;
    private final CompanyRepository companyRepository;
    private final CustomerRepository customerRepository;
    private final UserRepository userRepository;
    private final CashSessionRepository cashSessionRepository;
    private final CashMovementRepository cashMovementRepository;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    public PagareService(ActionLog audit, PagareRepository pagareRepository,
                         org.springframework.jdbc.core.JdbcTemplate db,
                         CompanyRepository companyRepository,
                         CustomerRepository customerRepository,
                         UserRepository userRepository,
                         CashSessionRepository cashSessionRepository,
                         CashMovementRepository cashMovementRepository) {
        this.audit = audit;
        this.pagareRepository = pagareRepository;
        this.db = db;
        this.companyRepository = companyRepository;
        this.customerRepository = customerRepository;
        this.userRepository = userRepository;
        this.cashSessionRepository = cashSessionRepository;
        this.cashMovementRepository = cashMovementRepository;
    }

    @Transactional(readOnly = true)
    public List<PagareResponse> findRecent(Long companyId) {
        return pagareRepository.findTop20ByCompanyIdOrderByFechaEmisionDesc(companyId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PagareResponse> findAuditHistory(Long companyId, String from, String to, String status, String q) {
        LocalDate fromDate = from != null && !from.isBlank() ? LocalDate.parse(from) : LocalDate.of(2000, 1, 1);
        LocalDate toDate = to != null && !to.isBlank() ? LocalDate.parse(to) : LocalDate.of(2999, 12, 31);
        String normalizedStatus = status != null && !status.isBlank()
                ? status.trim().toUpperCase(Locale.ROOT)
                : "";
        String queryPattern = q != null && !q.isBlank()
                ? "%" + q.trim().toUpperCase(Locale.ROOT) + "%"
                : "";

        return pagareRepository.search(companyId, fromDate, toDate, "", queryPattern)
                .stream()
                .map(this::toResponse)
                .filter(p -> normalizedStatus.isEmpty() || normalizedStatus.equals(p.status()))
                .toList();
    }

    @Transactional
    public PagareResponse create(Long companyId, Long userId, PagareCreateRequest request) {
        companyRepository.lockForOperations(companyId);
        if (request.saleId()!=null) throw new IllegalArgumentException("El crédito de venta se genera únicamente desde el POS.");
        var account = credit(companyId,request.customerId());
        if (account.limit()!=null && request.amount().compareTo(account.available())>0)
            throw new IllegalArgumentException("El monto supera el crédito disponible.");
        return issue(companyId,userId,request,null);
    }

    private PagareResponse issue(Long companyId, Long userId, PagareCreateRequest request, Sale sale) {
        return issue(companyId,userId,request,sale,null);
    }

    private PagareResponse issue(Long companyId, Long userId, PagareCreateRequest request, Sale sale, Long origin) {
        if (request.dueDate().isBefore(request.issueDate()))
            throw new IllegalArgumentException("El vencimiento no puede ser anterior a la emisión.");
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Empresa no encontrada."));

        Customer customer = customerRepository.findByIdAndCompanyId(request.customerId(), companyId)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado."));

        User user = userRepository.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));

        if (!customer.isActivo()) throw new IllegalArgumentException("Cliente inactivo.");

        Pagare pagare = new Pagare();
        pagare.setOrigin(origin);
        pagare.setCompany(company);
        pagare.setCustomer(customer);
        pagare.setSale(sale);
        pagare.setCreatedBy(user);
        pagare.setNumeroPagare(generatePagareNumber(companyId));
        pagare.setFechaEmision(request.issueDate());
        pagare.setFechaVencimiento(request.dueDate());
        pagare.setMonto(request.amount());
        pagare.setSaldo(request.amount());
        pagare.setEstado(resolveInitialStatus(request.dueDate(), request.amount()));
        pagare.setObservacion(request.observation());

        return toResponse(pagareRepository.save(pagare));
    }

    @Transactional
    public void replaceBalance(Pagare original, Long user, com.guarani.pos.sale.dto.Financing.Plan plan) {
        var sale = original.getSale();
        original.setSaldo(BigDecimal.ZERO);
        original.setEstado("REFINANCIADO");
        int index = 0;
        for (var row : plan.installments()) {
            var label = "Ref. " + original.getNumeroPagare() + " · Cuota " + (++index) + "/" + plan.installments().size();
            issue(original.getCompany().getId(),user,new PagareCreateRequest(original.getCustomer().getId(),
                    sale==null ? null : sale.getId(),today(),row.dueDate(),row.amount(),label),sale,original.getId());
        }
    }

    @Transactional
    public PagareResponse registerPayment(Long companyId, Long userId, Long pagareId, PagarePaymentRequest request) {
        companyRepository.lockForOperations(companyId);
        Pagare pagare = pagareRepository.findByIdAndCompanyId(pagareId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Pagare no encontrado."));

        User user = userRepository.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));

        if ("PAGADO".equalsIgnoreCase(pagare.getEstado())) {
            throw new IllegalArgumentException("El pagare ya esta pagado.");
        }

        if ("ANULADO".equalsIgnoreCase(pagare.getEstado())) {
            throw new IllegalArgumentException("El pagare esta anulado.");
        }

        if (request.amount().signum()<=0 || request.amount().scale()>2) {
            throw new IllegalArgumentException("Ingresá un monto positivo con hasta dos decimales.");
        }
        if (request.amount().compareTo(pagare.getSaldo()) > 0) {
            throw new IllegalArgumentException("El pago no puede superar el saldo pendiente.");
        }

        PagarePago pago = new PagarePago();
        pago.setPagare(pagare);
        pago.setMonto(request.amount());
        pago.setMetodoPago(request.paymentMethod());
        pago.setObservacion(request.observation());

        pagare.getPagos().add(pago);
        audit.record(companyId, userId, "Cobro a cliente", pagare.getNumeroPagare(),
                "Saldo: " + pagare.getSaldo(), "Saldo: " + pagare.getSaldo().subtract(request.amount()),
                request.paymentMethod() + " · " + request.amount());
        pagare.setSaldo(pagare.getSaldo().subtract(request.amount()));
        db.update("""
                update cobranza_gestion set cierre=case when compromiso_fecha < ? then 'CUMPLIDO TARDE' else 'CUMPLIDO' end
                where pagare_id=? and cierre is null and compromiso_monto <= saldo - ?
                """,today(),pagareId,pagare.getSaldo());

        registerCashIncomeIfNeeded(
                companyId,
                user,
                request.amount(),
                request.paymentMethod(),
                "Cobro de pagare " + pagare.getNumeroPagare() + " - " + pagare.getCustomer().getNombre()
        );

        if (pagare.getSaldo().compareTo(BigDecimal.ZERO) == 0) {
            pagare.setEstado("PAGADO");
        } else {
            pagare.setEstado("PARCIAL");
        }

        return toResponse(pagareRepository.save(pagare));
    }

    private void registerCashIncomeIfNeeded(Long companyId,
                                            User user,
                                            BigDecimal amount,
                                            String paymentMethod,
                                            String description) {
        if (!"EFECTIVO".equalsIgnoreCase(paymentMethod) || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        CashSession cashSession = cashSessionRepository
                .findFirstByCompany_IdAndUser_IdAndEstadoOrderByOpenedAtDesc(companyId, user.getId(), "ABIERTA")
                .orElseThrow(() -> new IllegalArgumentException("Debe abrir su propia caja para registrar este pago en efectivo."));

        CashMovement movement = new CashMovement();
        movement.setSource("COBRANZA");
        movement.setCashSession(cashSession);
        movement.setCompany(cashSession.getCompany());
        movement.setUser(user);
        movement.setType(CashMovementType.INGRESO);
        movement.setAmount(amount);
        movement.setDescription(description);
        cashMovementRepository.save(movement);
    }

    private static LocalDate today() {
        return LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
    }

    public record Summary(BigDecimal balance, BigDecimal overdue, BigDecimal upcoming) {}
    public record Credit(BigDecimal limit, BigDecimal outstanding, BigDecimal available) {}

    @Transactional(readOnly=true)
    public Summary summary(Long company) {
        var date = today();
        var totals = pagareRepository.totals(company,date,date.plusDays(7));
        return new Summary(totals.getBalance(),totals.getOverdue(),totals.getUpcoming());
    }

    @Transactional(readOnly=true)
    public Credit credit(Long company, Long customerId) {
        var customer = customerRepository.findByIdAndCompanyId(customerId,company)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado."));
        var limit = customer.getCreditLimit();
        var debt = pagareRepository.outstanding(company,customerId);
        return new Credit(limit, debt, limit == null ? BigDecimal.ZERO : limit.subtract(debt).max(BigDecimal.ZERO));
    }

    @Transactional
    public Credit configure(Long company, Long customerId, BigDecimal limit) {
        companyRepository.lockForOperations(company);
        var customer = customerRepository.findByIdAndCompanyId(customerId,company)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado."));
        customer.setCreditLimit(limit);
        return credit(company,customerId);
    }

    @Transactional
    public void finance(Sale sale, String due, com.guarani.pos.sale.dto.Financing terms) {
        var customer = sale.getCustomer();
        if (customer == null || !customer.isActivo()) throw new IllegalArgumentException("Seleccioná un cliente activo.");
        LocalDate date;
        try {
            date = LocalDate.parse(due == null ? "" : due);
        } catch (java.time.format.DateTimeParseException ex) {
            throw new IllegalArgumentException("Indicá el vencimiento del crédito.");
        }
        var company = sale.getCompany().getId();
        var issued = today();
        if (date.isBefore(issued) || date.getYear()>9994)
            throw new IllegalArgumentException("Revisá el primer vencimiento.");
        var plan = terms == null ? null : terms.calculate(sale.getTotal(),date);
        var debt = plan==null ? sale.getTotal() : plan.debt();
        if (debt.signum() <= 0 || credit(company,customer.getId()).available().compareTo(debt) < 0)
            throw new IllegalArgumentException("Crédito no habilitado o disponible insuficiente.");
        if (plan!=null) {
            sale.finance(terms,plan.interest());
            int n = 0;
            for (var row : plan.installments()) {
                var description = "Venta " + sale.getNumeroOperacion() + " · Cuota " + (++n) + "/" + terms.count();
                issue(company,sale.getCreatedBy().getId(),new PagareCreateRequest(customer.getId(),sale.getId(),
                        issued,row.dueDate(),row.amount(),description),sale);
            }
            return;
        }
        issue(company,sale.getCreatedBy().getId(), new PagareCreateRequest(customer.getId(),sale.getId(),
                today(),date,sale.getTotal(),"Venta " + sale.getNumeroOperacion()), sale);
    }

    @Transactional(readOnly=true)
    public byte[] plan(Long company, Long sale) {
        var rows = pagareRepository.findByCompanyIdAndSaleIdOrderByFechaVencimientoAsc(company,sale).stream()
                .filter(n -> !"REFINANCIADO".equals(n.getEstado())).toList();
        if (rows.isEmpty() || rows.get(0).getSale().getInstallmentCount()==null
                || !"CONFIRMADA".equals(rows.get(0).getSale().getEstado()))
            throw new IllegalArgumentException("No hay plan vigente para esta venta.");
        return PaymentPlanPdf.render(rows);
    }

    @Transactional
    public void reconcile(Sale sale) {
        if (!"CREDITO_CLIENTE".equals(sale.getMetodoPago())) return;
        var notes = pagareRepository.findByCompanyIdAndSaleIdOrderByFechaVencimientoAsc(sale.getCompany().getId(),sale.getId());
        if (notes.isEmpty()) throw new IllegalArgumentException("No se encontró la cuenta de la venta.");
        if (notes.stream().anyMatch(n -> n.getOrigin()!=null))
            throw new IllegalArgumentException("La venta tiene deuda refinanciada. No se puede revertir automáticamente.");
        for (var n : notes) {
            db.update("update cobranza_gestion set cierre='REVISAR' where pagare_id=? and compromiso_fecha is not null and cierre is null",n.getId());
        }
        if (sale.getInstallmentCount()!=null) {
            if (!"ANULADA".equals(sale.getEstado()))
                throw new IllegalArgumentException("Las devoluciones de planes en cuotas requieren refinanciación. No se aplicaron cambios.");
            if (notes.stream().anyMatch(n -> n.getSaldo().compareTo(n.getMonto())!=0))
                throw new IllegalArgumentException("El plan ya tiene cobros. Se requiere reintegrarlos antes de anular.");
            for (var n : notes) {
                n.setEstado("ANULADO");
                n.setSaldo(BigDecimal.ZERO);
            }
            return;
        }
        var note = notes.get(0);
        var paid = note.getMonto().subtract(note.getSaldo());
        var net = "ANULADA".equals(sale.getEstado()) ? BigDecimal.ZERO : sale.getTotal();
        if (net.compareTo(paid)<0)
            throw new IllegalArgumentException("La devolución supera el saldo. Requiere reintegrar cobros ya registrados.");
        note.setMonto(net);
        note.setSaldo(net.subtract(paid));
        note.setEstado(net.signum()==0 ? "ANULADO" : note.getSaldo().signum()==0 ? "PAGADO" :
                paid.signum()>0 ? "PARCIAL" : "PENDIENTE");
    }

    private String generatePagareNumber(Long companyId) {
        long next = pagareRepository.countByCompanyId(companyId) + 1;
        String period = YearMonth.now().toString().replace("-", "");
        return "PG-" + period + "-" + new DecimalFormat("000000").format(next);
    }

    private String resolveInitialStatus(LocalDate dueDate, BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return "PAGADO";
        }
        if (dueDate.isBefore(today())) {
            return "VENCIDO";
        }
        return "PENDIENTE";
    }

    private PagareResponse toResponse(Pagare pagare) {
        return new PagareResponse(
                pagare.getId(),
                pagare.getNumeroPagare(),
                pagare.getCustomer().getId(),
                pagare.getCustomer().getNombre(),
                pagare.getSale() != null ? pagare.getSale().getId() : null,
                pagare.getFechaEmision(),
                pagare.getFechaVencimiento(),
                pagare.getMonto(),
                pagare.getSaldo(),
                pagare.getSaldo().signum()>0 && !"ANULADO".equals(pagare.getEstado())
                        && pagare.getFechaVencimiento().isBefore(today()) ? "VENCIDO" : pagare.getEstado(),
                pagare.getObservacion(),
                pagare.getSale()!=null && pagare.getSale().getInstallmentCount()!=null,
                pagare.getOrigin(),
                pagare.getPagos().stream()
                        .map(p -> new PagarePaymentResponse(
                                p.getId(),
                                p.getFechaPago(),
                                p.getMonto(),
                                p.getMetodoPago(),
                                p.getObservacion()
                        ))
                        .toList()
        );
    }
}

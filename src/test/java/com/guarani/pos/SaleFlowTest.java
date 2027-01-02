package com.guarani.pos;

import com.guarani.pos.treasury.TreasuryService;
import com.guarani.pos.treasury.PosSettlements;
import java.util.UUID;
import com.guarani.pos.cash.dto.*;
import com.guarani.pos.cash.model.CashMovementType;
import com.guarani.pos.cash.service.CashSessionService;
import com.guarani.pos.sale.dto.*;
import com.guarani.pos.budget.dto.*;
import com.guarani.pos.budget.service.BudgetService;
import com.guarani.pos.product.dto.ProductRequest;
import com.guarani.pos.product.service.ProductService;
import com.guarani.pos.sale.service.SaleService;
import com.guarani.pos.security.JwtUserDetails;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class SaleFlowTest extends PostgresTestBase {
    @Autowired com.guarani.pos.dashboard.service.FinanceService finance;

    @Test
    void marginUsesOriginalCostAndNetLines() {
        var month = java.time.YearMonth.now(java.time.ZoneId.of("America/Asuncion"));
        db.update("update producto set precio_costo=3000 where id=1");
        var sale = sell(1L,3,24000,0);
        db.update("update producto set precio_costo=7000 where id=1");
        refund(sale.id(),1);
        var report = finance.report(1,month);
        var current = report.months().get(0);
        assertThat(report.months()).hasSize(6);
        assertThat(current.sales()).isEqualByComparingTo("16000");
        assertThat(current.cost()).isEqualByComparingTo("6000");
        assertThat(current.gross()).isEqualByComparingTo("10000");
        assertThat(current.margin()).isEqualByComparingTo("62.50");
        assertThat(current.collected()).isEqualByComparingTo("16000");
        assertThat(report.products().get(0).profit()).isEqualByComparingTo("10000");
        assertThat(report.inventory().value()).isEqualByComparingTo("56000");
        db.update("update venta_detalle set costo_unitario_venta=null");
        assertThat(finance.report(1,month).months().get(0).result()).isNull();
        assertThat(finance.report(2,month).months().get(0).sales()).isZero();
    }
    @Autowired com.guarani.pos.pagare.service.PagareService debts;

    @Test
    void installmentScheduleAndDepositReconcile() {
        var first = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion")).plusYears(1).withMonth(1).withDayOfMonth(31);
        var terms = new Financing(amount(5000),"EFECTIVO",3,"MENSUAL",amount(10));
        var preview = terms.calculate(amount(20001),first);
        assertThat(preview.installments().get(1).dueDate()).isEqualTo(first.plusMonths(1));
        assertThat(preview.installments().get(2).dueDate()).isEqualTo(first.plusMonths(2));
        assertThat(preview.installments().get(2).amount()).isEqualByComparingTo("5501");
        assertThat(new Financing(amount(0),"EFECTIVO",2,"SEMANAL",amount(0)).calculate(amount(100),first)
                .installments().get(1).dueDate()).isEqualTo(first.plusDays(7));
        var customer = db.queryForObject("insert into cliente(empresa_id,nombre) values(1,'Cuotas') returning id",Long.class);
        var token = new TestingAuthenticationToken("test",null,"ROLE_ADMIN_EMPRESA");
        token.setDetails(new JwtUserDetails(1L,1L,"principal","shared","SHARED","test","ADMIN_EMPRESA"));
        SecurityContextHolder.getContext().setAuthentication(token);
        try {
            java.util.function.Function<Financing, SaleResponse> create = f -> sales.create(1L,1L,
                    new SaleCreateRequest(customer,"CREDITO_CLIENTE",amount(6000),null,null,
                        List.of(new SalePaymentRequest("CREDITO_CLIENTE",amount(20000),first.toString(),f)),
                        List.of(new SaleItemRequest(1L,amount(2),null))));
            debts.configure(1L,customer,amount(16000));
            assertThatThrownBy(() -> create.apply(terms)).hasMessageContaining("Crédito");
            stock(10);
            debts.configure(1L,customer,amount(20000));
            var sale = create.apply(terms);
            assertThat(cash.getCurrent(1L,1L).expectedCash()).isEqualByComparingTo("10000");
            assertThat(cash.getCurrent(1L,1L).totalSystem()).isEqualByComparingTo("5000");
            assertThat(debts.summary(1L).balance()).isEqualByComparingTo("16500");
            var monthly = finance.report(1, java.time.YearMonth.now(java.time.ZoneId.of("America/Asuncion")));
            assertThat(monthly.months().get(0).collected()).isEqualByComparingTo("5000");
            assertThat(monthly.forecast().stream().map(com.guarani.pos.dashboard.service.FinanceService.Horizon::receivable)
                    .reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("16500");
            assertThat(debts.plan(1L,sale.id())).startsWith("%PDF".getBytes());
            assertThatThrownBy(() -> debts.plan(2L,sale.id())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> refund(sale.id(),1)).hasMessageContaining("refinanciación");
            sales.cancel(1L,1L,sale.id(),new SaleCancelRequest("Error"));
            assertThat(debts.summary(1L).balance()).isZero();
            assertThat(cash.getCurrent(1L,1L).totalSystem()).isZero();
            var second = create.apply(new Financing(amount(5000),"TRANSFERENCIA",2,"QUINCENAL",amount(0)));
            assertThat(cash.getCurrent(1L,1L).transferSystem()).isEqualByComparingTo("5000");
            assertThat(cash.getCurrent(1L,1L).expectedCash()).isEqualByComparingTo("5000");
            var notes = debts.findAuditHistory(1L,null,null,null,null).stream().filter(p -> second.id().equals(p.saleId())).toList();
            assertThat(notes).hasSize(2);
            assertThat(notes.get(0).dueDate()).isEqualTo(first.plusDays(15));
            debts.registerPayment(1L,1L,notes.get(1).id(),new com.guarani.pos.pagare.dto.PagarePaymentRequest(amount(500),"EFECTIVO",null));
            assertThat(debts.summary(1L).balance()).isEqualByComparingTo("14500");
            assertThatThrownBy(() -> sales.cancel(1L,1L,second.id(),new SaleCancelRequest("Error"))).hasMessageContaining("cobros");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void customerCreditTracksCashOnlyWhenCollected() {
        var customer = db.queryForObject("insert into cliente(empresa_id,nombre) values(1,'Cuenta') returning id",Long.class);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var request = new SaleCreateRequest(customer,"CREDITO_CLIENTE",null,null,null,
                List.of(new SalePaymentRequest("CREDITO_CLIENTE",amount(20000),today.plusDays(7).toString())),
                List.of(new SaleItemRequest(1L,amount(2),null)));
        var token = new TestingAuthenticationToken("test", null, "ROLE_ADMIN_EMPRESA");
        token.setDetails(new JwtUserDetails(1L,1L,"principal","shared","SHARED","test","ADMIN_EMPRESA"));
        SecurityContextHolder.getContext().setAuthentication(token);
        try {
            assertThatThrownBy(() -> sales.create(1L,1L,request)).hasMessageContaining("Crédito");
            stock(10);
            debts.configure(1L,customer,amount(25000));
            var sale = sales.create(1L,1L,request);
            assertThatThrownBy(() -> sales.create(1L,1L,request)).hasMessageContaining("Crédito");
            stock(8);
            assertThat(debts.summary(1L).upcoming()).isEqualByComparingTo("20000");
            assertThat(debts.summary(2L).balance()).isZero();
            assertThat(cash.getCurrent(1L,1L).totalSystem()).isZero();
            var note = debts.findAuditHistory(1L,null,null,null,null).get(0);
            assertThat(note.saleId()).isEqualTo(sale.id());
            var partial = new com.guarani.pos.pagare.dto.PagarePaymentRequest(amount(4000),"EFECTIVO",null);
            assertThatThrownBy(() -> debts.registerPayment(2L,1L,note.id(),partial)).isInstanceOf(IllegalArgumentException.class);
            debts.registerPayment(1L,1L,note.id(),partial);
            var movement = cash.getCurrentMovements(1L,1L).get(0);
            assertThat(movement.source()).isEqualTo("COBRANZA");
            assertThatThrownBy(() -> cash.cancelMovement(1L,1L,movement.id(),new CashMovementCancelRequest("Test")))
                    .hasMessageContaining("vinculado");
            assertThatThrownBy(() -> cash.updateMovement(1L,1L,movement.id(),
                    new CashMovementUpdateRequest(CashMovementType.RETIRO,amount(20),"Test")))
                    .hasMessageContaining("vinculado");
            assertThatThrownBy(() -> sales.cancel(1L,1L,sale.id(),new SaleCancelRequest("Prueba"))).hasMessageContaining("reintegrar");
            refund(sale.id(),1);
            stock(9);
            assertThat(debts.summary(1L).balance()).isEqualByComparingTo("6000");
            debts.registerPayment(1L,1L,note.id(),new com.guarani.pos.pagare.dto.PagarePaymentRequest(amount(6000),"TRANSFERENCIA",null));
            assertThat(debts.credit(1L,customer).available()).isEqualByComparingTo("25000");
            assertThat(cash.getCurrent(1L,1L).expectedCash()).isEqualByComparingTo("9000");
            var second = sales.create(1L,1L,request);
            sales.cancel(1L,1L,second.id(),new SaleCancelRequest("Prueba"));
            assertThat(debts.summary(1L).balance()).isZero();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
    @Autowired CashSessionService cash;
    @Autowired SaleService sales;
    @Autowired JdbcTemplate db;
    @Autowired ProductService products;
    @Autowired BudgetService budgets;
    @Autowired com.guarani.pos.commission.CommissionService commissions;

    private BudgetResponse order(long seller) {
        var quote = budgets.create(1L, seller, new BudgetCreateRequest(null, null, null, null,
                List.of(new BudgetItemRequest(1L, amount(2), null))));
        return budgets.send(1L, seller, quote.id());
    }

    @Test
    void commissionUsesCheckoutRateAndReconcilesReturnsAfterPayment() {
        db.update("insert into usuario(id,empresa_id,cedula,nombre_completo,password_hash,rol_codigo,estado) values(302,1,'302','Comisiones','test','VENDEDOR','ACTIVO')");
        var pending = order(302);
        commissions.configure(1,302,new BigDecimal("5.25"),amount(0));
        assertThat(commissions.orders(1,302,0)).isEmpty();
        var sale = collect(pending);
        commissions.configure(1,302,amount(10),new BigDecimal("5.25"));
        assertThat(commissions.orders(1,302,0).get(0).amount()).isEqualTo(1050);
        assertThat(commissions.orders(2,302,0)).isEmpty();
        assertThatThrownBy(() -> commissions.configure(2,302,amount(3),amount(10))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> commissions.configure(1,302,amount(101),amount(10))).isInstanceOf(IllegalArgumentException.class);
        commissions.pay(1,302,1,400,0,"Parcial");
        assertThatThrownBy(() -> commissions.pay(1,302,1,400,0,"Parcial")).isInstanceOf(IllegalArgumentException.class);
        commissions.pay(1,302,1,650,400,"Saldo");
        assertThat(commissions.payments(1,302,0)).hasSize(2);
        assertThat(commissions.payments(2,302,0)).isEmpty();
        assertThat(cash.getCurrent(1L,1L).totalSystem()).isEqualByComparingTo("20000");
        refund(sale.id(),1);
        var row = commissions.list(1).stream().filter(r -> r.id()==302).findFirst().orElseThrow();
        assertThat(row.earned() - row.paid()).isEqualTo(-525);
        assertThatThrownBy(() -> commissions.pay(1,302,1,1,1050,"Extra")).isInstanceOf(IllegalArgumentException.class);
        var second = collect(order(302));
        assertThat(commissions.orders(1,302,0)).anyMatch(o -> o.amount()==2000);
        sales.cancel(1L,1L,second.id(),new SaleCancelRequest("Prueba"));
        assertThat(commissions.orders(1,302,0)).anyMatch(o -> o.amount()==0 && o.status().equals("ANULADA"));
    }

    private SaleResponse collect(BudgetResponse b) {
        var token = new TestingAuthenticationToken("test", null, "ROLE_ADMIN_EMPRESA");
        token.setDetails(new JwtUserDetails(1L, 1L, "principal", "shared", "SHARED", "test", "ADMIN_EMPRESA"));
        SecurityContextHolder.getContext().setAuthentication(token);
        try {
            return budgets.collect(1L, 1L, b.id(), b.dispatchId(), new CheckoutPayment(amount(6000), List.of(
                    new SalePaymentRequest("EFECTIVO", amount(5000), null),
                    new SalePaymentRequest("TARJETA_DEBITO", amount(15000), null))));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void checkoutIsAtomicAndOnlyOneCashierCanCollect() throws Exception {
        db.update("insert into usuario(id,empresa_id,cedula,nombre_completo,password_hash,rol_codigo,estado) values(301,1,'301','Seller','test','VENDEDOR','ACTIVO')");
        var quote = budgets.create(1L, 301L, new BudgetCreateRequest(null, null, null, null,
                List.of(new BudgetItemRequest(1L, amount(2), null))));
        assertThatThrownBy(() -> budgets.send(1L, 1L, quote.id())).hasMessageContaining("no encontrado");
        var first = budgets.send(1L, 301L, quote.id());
        assertThat(sales.getReports(1L, 1L, null, null).bySeller()).isEmpty();
        assertThat(budgets.pending(1L, null)).hasSize(1);
        assertThat(budgets.pending(1L, 1L)).isEmpty();
        assertThat(budgets.pending(2L, null)).isEmpty();
        assertThatThrownBy(() -> budgets.convertToSale(1L, 1L, first.id())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> budgets.changeStatus(1L, first.id(), "PENDIENTE")).hasMessageContaining("retir");
        budgets.withdraw(1L, 301L, first.id(), first.dispatchId());
        var sent = budgets.send(1L, 301L, quote.id());
        assertThatThrownBy(() -> collect(first)).hasMessageContaining("retirado");
        db.update("update producto set precio_venta=9000 where id=1");
        assertThatThrownBy(() -> collect(sent)).hasMessageContaining("precio");
        db.update("update producto set precio_venta=10000 where id=1");
        stock(10);
        assertThat(cash.getCurrent(1L,1L).totalSystem()).isZero();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> charge = () -> {
                try { collect(sent); return true; }
                catch (IllegalArgumentException ex) {
                    assertThat(ex).hasMessageContaining("ya se cobró");
                    return false;
                }
            };
            var results = pool.invokeAll(List.of(charge, charge));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(true, false);
        } finally { pool.shutdownNow(); }
        stock(8);
        assertThat(cash.getCurrent(1L,1L).totalSystem()).isEqualByComparingTo("20000");
        assertThat(budgets.pending(1L, null)).isEmpty();
        var ticket = sales.getTicket(1L, 1L, budgets.findRecent(1L, 301L).get(0).saleId());
        assertThat(ticket.sellerName()).isEqualTo("Seller");
        assertThat(ticket.cashierName()).isNotEqualTo(ticket.sellerName());
        sell(1, 1, 9000, 0);
        var report = sales.getReports(1L, 1L, null, null);
        assertThat(report.byCashier()).hasSize(1);
        assertThat(report.bySeller()).hasSize(2);
        var seller = report.bySeller().get(0);
        assertThat(seller.sellerId()).isEqualTo(301L);
        assertThat(seller.sellerName()).isEqualTo(ticket.sellerName());
        assertThat(seller.orderCount()).isOne();
        assertThat(seller.directCount()).isZero();
        assertThat(seller.netTotal()).isEqualByComparingTo("20000");
        var direct = report.bySeller().get(1);
        assertThat(direct.sellerId()).isEqualTo(1L);
        assertThat(direct.directCount()).isOne();
        assertThat(direct.discountTotal()).isEqualByComparingTo("1000");
        assertThat(direct.netTotal().add(seller.netTotal())).isEqualByComparingTo(report.summary().netTotal());
        assertThat(sales.getReports(1L, 1L, "2000-01-01", "2000-01-01").bySeller()).isEmpty();
        assertThat(db.queryForObject("select count(*) from presupuesto p join venta v on p.venta_id=v.id where p.creado_por_usuario_id=301 and v.creado_por_usuario_id=1", Integer.class)).isOne();
    }

    static BigDecimal amount(long n) { return BigDecimal.valueOf(n); }

    @BeforeEach
    void setup() {
        assertThat(db.queryForObject("select current_schema()", String.class)).isEqualTo(SCHEMA);
        db.execute("truncate auditoria_accion, alerta_config cascade");
        db.execute("truncate venta, caja_turno, producto, tesoreria_cuenta cascade");
        db.update("insert into producto(id,empresa_id,codigo,nombre,precio_venta,stock_actual) values (1,1,'A','Test',10000,10)");
        cash.open(1L, 1L, new CashOpenRequest(amount(5000), null));
    }

    @Test
    void historySupportsEitherDateAndIncludesFractionalSeconds() {
        var day = java.time.LocalDate.of(2026,1,10);
        db.update("update caja_turno set fecha_apertura='2026-01-10 23:59:59.900'");
        assertThat(cash.getHistory(1L,day.plusDays(1),null,null)).isEmpty();
        assertThat(cash.getHistory(1L,null,day.minusDays(1),"ABIERTA")).isEmpty();
        assertThat(cash.getHistory(1L,day,day,"ABIERTA")).hasSize(1);
        assertThat(cash.getHistory(2L,null,null,null)).isEmpty();
    }

    SaleResponse sell(long user, int units, int paid, int debit) {
        var token = new TestingAuthenticationToken("test", null, "ROLE_ADMIN_EMPRESA");
        token.setDetails(new JwtUserDetails(user, 1L, "principal", "shared", "SHARED", "test", "ADMIN_EMPRESA"));
        SecurityContextHolder.getContext().setAuthentication(token);
        try {
            var payments = new java.util.ArrayList<SalePaymentRequest>();
            if (paid > 0) payments.add(new SalePaymentRequest("EFECTIVO", amount(paid), null));
            if (debit > 0) payments.add(new SalePaymentRequest("TARJETA_DEBITO", amount(debit), null));
            return sales.create(1L, user, new SaleCreateRequest(null, "EFECTIVO", amount(paid),
                    amount(units * 10000L - paid - debit), null, payments,
                    List.of(new SaleItemRequest(1L, amount(units), null))));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    SaleResponse refund(long id, int units) {
        return sales.partialReturn(1L, 1L, id, new SaleReturnRequest("Test",
                List.of(new SaleReturnItemRequest(1L, amount(units)))));
    }

    void stock(int expected) {
        assertThat(db.queryForObject("select stock_actual from producto where id=1", BigDecimal.class))
                .isEqualByComparingTo(amount(expected));
    }

    @Test
    void mixedSaleAndPartialReturn() {
        var sale = sell(1, 10, 60000, 40000);
        stock(0);
        refund(sale.id(), 3);
        stock(3);
        var report = sales.getReports(1L, 1L, null, null);
        assertThat(report.summary().netTotal()).isEqualByComparingTo("70000");
        assertThat(report.bySeller().get(0).netTotal()).isEqualByComparingTo("70000");
        assertThat(report.bySeller().get(0).returnTotal()).isEqualByComparingTo("30000");
        assertThat(report.incidents().get(0).amount()).isEqualByComparingTo("30000");
        assertThatThrownBy(() -> refund(sale.id(), 8)).isInstanceOf(IllegalArgumentException.class);
        cash.registerMovement(1L, 1L, new CashMovementRequest(CashMovementType.INGRESO, amount(1000), "Test"));
        cash.registerMovement(1L, 1L, new CashMovementRequest(CashMovementType.RETIRO, amount(500), "Test"));
        var current = cash.getCurrent(1L, 1L);
        assertThat(current.cashSystem()).isEqualByComparingTo("42000");
        assertThat(current.debitCardSystem()).isEqualByComparingTo("28000");
        assertThat(current.totalSystem()).isEqualByComparingTo("70000");
        assertThat(sales.getOperationalSummary(1L, null).netOperationalTotal()).isEqualByComparingTo("70000");
        var closed = cash.close(1L, 1L, new CashCloseRequest(amount(47500), null));
        assertThat(closed.difference()).isZero();
        assertThatThrownBy(() -> refund(sale.id(), 1)).hasMessageContaining("caja original");
        stock(3);
        assertThat(cash.getCloseReport(1L, 1L, closed.id()).totalSystem()).isEqualByComparingTo("70000");
    }

    @Test
    void successiveReturnsExhaustDiscountedLine() {
        var sale = sell(1, 3, 10000, 10000);
        refund(sale.id(), 1);
        refund(sale.id(), 1);
        assertThat(refund(sale.id(), 1).total()).isZero();
        assertThat(cash.getCurrent(1L, 1L).totalSystem()).isZero();
        stock(10);
    }

    @Test
    void cancellationOnlyOnce() {
        var sale = sell(1, 2, 0, 18000);
        assertThat(cash.getCurrent(1L, 1L).expectedCash()).isEqualByComparingTo("5000");
        var request = new SaleCancelRequest("Test");
        sales.cancel(1L, 1L, sale.id(), request);
        var canceled = sales.getReports(1L, 1L, null, null).bySeller().get(0);
        assertThat(canceled.canceledCount()).isOne();
        assertThat(canceled.netTotal()).isZero();
        assertThat(canceled.averageTicket()).isZero();
        assertThat(sales.getReports(1L, 1L, null, null).incidents().get(0).amount()).isEqualByComparingTo("18000");
        assertThat(sales.getOperationalSummary(1L, null).canceledTotal()).isEqualByComparingTo("18000");
        assertThatThrownBy(() -> sales.cancel(1L, 1L, sale.id(), request)).isInstanceOf(IllegalArgumentException.class);
        stock(10);
        assertThat(cash.getCurrent(1L, 1L).totalSystem()).isZero();
    }

    @Autowired TreasuryService treasury;
    @Autowired PosSettlements pos;

    @Test
    void cashForecastSeparatesUnsettledMoneyAndDetectsShortfall() {
        var today=java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var month=java.time.YearMonth.from(today);
        treasury.create(1,1,new TreasuryService.NewAccount("A","Banco","1234",amount(1000)));
        long account=treasury.accounts(1).get(0).id();
        pos.configure(1,1,new PosSettlements.Rule(PosSettlements.Method.TARJETA_DEBITO,account,amount(2)));
        sell(1,1,0,10000);
        var id=db.queryForObject("""
            insert into gasto_recurrente(empresa_id,categoria,concepto,monto,inicio)
            values(1,'OTROS','Proyección',8000,?) returning id
            """,Long.class,today.plusDays(8));
        try {
            var projection=finance.report(1,month.minusMonths(1)).projection();
            assertThat(projection.periods()).extracting(p->p.days()).containsExactly(7,15,30,90);
            assertThat(projection.opening()).isEqualByComparingTo("6000");
            assertThat(projection.periods().get(0).closing()).isEqualByComparingTo("6000");
            assertThat(projection.periods().get(1).closing()).isEqualByComparingTo("-2000");
            assertThat(projection.periods().get(1).withPos()).isEqualByComparingTo("7800");
            assertThat(projection.firstDeficit()).isEqualTo(today.plusDays(8));
            assertThat(projection.periods().get(3).expenses()).isEqualByComparingTo("24000");
            assertThat(finance.report(2,month).projection().pendingCredits()).isZero();
            pos.settle(1,1,new PosSettlements.Match(List.of(pos.panel(1).pending().get(0).id()),"ABC",amount(9800)));
            var after=finance.report(1,month).projection();
            assertThat(after.pendingCredits()).isZero();
            assertThat(after.periods().get(1).closing()).isEqualByComparingTo("7800");
            assertThat(after.periods().get(1).withPos()).isEqualByComparingTo("7800");
        } finally {
            db.update("delete from gasto_recurrente where id=?",id);
        }
    }

    @Test
    void statementReviewAndAtomicConfirmation() {
        treasury.create(1,1,new TreasuryService.NewAccount("A","Banco","1234",amount(0)));
        long account=treasury.accounts(1).get(0).id();
        pos.configure(1,1,new PosSettlements.Rule(PosSettlements.Method.TARJETA_DEBITO,account,amount(2)));
        sell(1,1,0,10000);
        sell(1,1,0,10000);
        var file=new org.springframework.mock.web.MockMultipartFile("file","test.csv","text/csv",
            "Fecha;Referencia;Importe\n01/01/2027;AB;9.800,00\n2027-01-02;CD;9800".getBytes());
        var lines=com.guarani.pos.treasury.BankStatement.read(file);
        var data=pos.preview(1,account,lines);
        assertThat(data.rows().get(0).status()).isEqualTo("Varias opciones");
        assertThatThrownBy(()->pos.preview(2,account,lines)).hasMessageContaining("Cuenta");
        var first=new PosSettlements.Pick(2,List.of(data.payments().get(0).id()));
        var second=new PosSettlements.Pick(3,List.of(data.payments().get(1).id()));
        assertThatThrownBy(()->pos.confirm(1,1,account,lines,List.of(first,new PosSettlements.Pick(3,first.ids()))))
            .hasMessageContaining("repetido");
        assertThat(treasury.accounts(1).get(0).balance()).isZero();
        pos.confirm(1,1,account,lines,List.of(first,second));
        assertThat(treasury.accounts(1).get(0).balance()).isEqualByComparingTo("19600");
        assertThat(pos.panel(1).history().get(0).bankDate()).hasToString("2027-01-02");
        assertThat(pos.preview(1,account,lines).rows()).allMatch(r->r.suggested()==null);
        assertThatThrownBy(()->pos.confirm(1,1,account,lines,List.of(first))).hasMessageContaining("registrada");
    }

    @Test
    void settleMixedSalesAndReverseOnlyTheRefundedPart() {
        treasury.create(1,1,new TreasuryService.NewAccount("A","Banco","1234",amount(0)));
        long account=treasury.accounts(1).get(0).id();
        var method=PosSettlements.Method.TARJETA_DEBITO;
        pos.configure(1,1,new PosSettlements.Rule(method,account,amount(2)));
        var sale=sell(1,2,10000,10000);
        pos.configure(1,1,new PosSettlements.Rule(method,account,amount(3)));
        sell(1,1,0,10000);
        var ids=pos.panel(1).pending().stream().map(PosSettlements.Pending::id).toList();
        assertThat(ids).hasSize(2);
        assertThat(pos.panel(2).pending()).isEmpty();
        assertThat(treasury.accounts(1).get(0).balance()).isZero();
        assertThatThrownBy(()->pos.settle(1,1,new PosSettlements.Match(ids,"A",amount(20000))))
            .hasMessageContaining("neto");
        var match=new PosSettlements.Match(ids,"A",amount(19500));
        pos.settle(1,1,match);
        assertThatThrownBy(()->pos.settle(1,1,match)).hasMessageContaining("pendientes");
        assertThat(pos.panel(1).history().get(0).fee()).isEqualByComparingTo("500");
        refund(sale.id(),1);
        var reversal=List.of(pos.panel(1).pending().get(0).id());
        assertThatThrownBy(()->pos.settle(1,1,new PosSettlements.Match(reversal,"a",amount(-4900))))
            .hasMessageContaining("referencia");
        pos.settle(1,1,new PosSettlements.Match(reversal,"B",amount(-4900)));
        assertThat(pos.panel(1).pending()).isEmpty();
        assertThat(treasury.accounts(1).get(0).balance()).isEqualByComparingTo("14600");
        assertThat(finance.report(1,java.time.YearMonth.now(java.time.ZoneId.of("America/Asuncion")))
            .months().get(0).processorFees()).isEqualByComparingTo("400");
    }

    @Test
    void transfersConserveMoneyAndExpensesReverseInTheirOwnAccount() {
        treasury.create(1,1,new TreasuryService.NewAccount("A","Banco","1234",amount(2000)));
        treasury.create(1,1,new TreasuryService.NewAccount("B","Banco","5678",amount(0)));
        var accounts=treasury.accounts(1);
        long a=accounts.get(0).id(), b=accounts.get(1).id();
        var deposit=new TreasuryService.Movement(TreasuryService.Type.DEPOSITO,null,a,amount(3000),"Depósito",null,UUID.randomUUID());
        treasury.move(1,1,deposit);
        treasury.move(1,1,deposit);
        assertThat(treasury.summary(1,1).cash()).isEqualByComparingTo("2000");
        assertThat(treasury.summary(1,1).total()).isEqualByComparingTo("7000");
        assertThatThrownBy(()->treasury.move(1,1,new TreasuryService.Movement(TreasuryService.Type.DEPOSITO,
                null,a,amount(3000),"Sin saldo",null,UUID.randomUUID()))).isInstanceOf(IllegalArgumentException.class);
        treasury.move(1,1,new TreasuryService.Movement(TreasuryService.Type.TRANSFERENCIA,a,b,amount(4000),"Pase",null,UUID.randomUUID()));
        assertThatThrownBy(()->treasury.move(1,1,new TreasuryService.Movement(TreasuryService.Type.RETIRO,
                a,null,amount(2000),"Sin saldo",null,UUID.randomUUID()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(treasury.summary(1,1).cash()).isEqualByComparingTo("2000");
        treasury.move(1,1,new TreasuryService.Movement(TreasuryService.Type.RETIRO,b,null,amount(500),"Caja",null,UUID.randomUUID()));
        assertThat(treasury.summary(1,1).total()).isEqualByComparingTo("7000");
        assertThat(treasury.summary(1,1).myCash()).isEqualByComparingTo("2500");
        var today=java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var req=new com.guarani.pos.dashboard.service.FinanceService.ExpenseRequest(
                today,"SERVICIOS","Red",amount(1000),UUID.randomUUID(),"BANCO",null,null,b);
        finance.register(1,1,req);
        finance.register(1,1,req);
        assertThat(treasury.summary(1,1).total()).isEqualByComparingTo("6000");
        var expense=finance.report(1,java.time.YearMonth.from(today)).expenses().get(0);
        assertThat(expense.account()).isEqualTo("B");
        finance.cancel(1,1,expense.id());
        assertThat(treasury.accounts(1).get(1).balance()).isEqualByComparingTo("3500");
        assertThat(treasury.history(1,null,null).items()).hasSize(5);
        var last=treasury.accounts(1).get(1).lastId();
        assertThatThrownBy(()->treasury.review(1,1,new TreasuryService.Review(b,0L,amount(3500),null,UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class);
        treasury.review(1,1,new TreasuryService.Review(b,last,amount(3200),"Comisión pendiente",UUID.randomUUID()));
        assertThat(treasury.checks(1,b).get(0).difference()).isEqualByComparingTo("-300");
        assertThat(treasury.summary(1,1).total()).isEqualByComparingTo("7000");
    }

    @Test
    void expensesAffectOnlyTheirOriginalOpenSession() {
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var payment = new com.guarani.pos.dashboard.service.FinanceService.ExpenseRequest(
                today,"SERVICIOS","Luz",amount(1200),java.util.UUID.randomUUID(),"CAJA","FC-1",null,null);
        finance.register(1,1,payment);
        finance.register(1,1,payment);
        assertThat(cash.getCurrent(1L,1L).expectedCash()).isEqualByComparingTo("3800");
        var item = finance.report(1,java.time.YearMonth.from(today)).expenses().get(0);
        assertThat(item.receipt()).isEqualTo("FC-1");
        var withdrawal = cash.getCurrentMovements(1L,1L).get(0);
        assertThat(withdrawal.source()).isEqualTo("GASTO");
        assertThatThrownBy(() -> cash.cancelMovement(1L,1L,withdrawal.id(),new CashMovementCancelRequest("Error")))
                .isInstanceOf(IllegalArgumentException.class);
        finance.cancel(1,1,item.id());
        assertThat(cash.getCurrent(1L,1L).expectedCash()).isEqualByComparingTo("5000");
        finance.register(1,1,new com.guarani.pos.dashboard.service.FinanceService.ExpenseRequest(
                today,"SERVICIOS","Agua",amount(500),java.util.UUID.randomUUID(),"CAJA",null,null,null));
        long id = finance.report(1,java.time.YearMonth.from(today)).expenses().get(0).id();
        cash.close(1L,1L,new CashCloseRequest(amount(4500),null));
        assertThatThrownBy(() -> finance.cancel(1,1,id)).hasMessageContaining("cerrada");
        assertThat(finance.report(1,java.time.YearMonth.from(today)).months().get(0).expenses()).isEqualByComparingTo("500");
    }

    @Test
    void alertThresholdsUseRealOperationsAndIgnoreDescriptionEdits() {
        db.update("insert into alerta_config values (1,20,2,500,1000,20)");
        var first = sell(1,1,8001,0);
        sales.cancel(1L,1L,first.id(),new SaleCancelRequest("Error"));
        assertThat(db.queryForObject("select count(*) from alerta_admin",Integer.class)).isZero();
        var second = sell(1,1,8000,0);
        sales.cancel(1L,1L,second.id(),new SaleCancelRequest("Error"));
        var m = cash.registerMovement(1L,1L,new CashMovementRequest(CashMovementType.RETIRO,amount(900),"Test"));
        cash.updateMovement(1L,1L,m.id(),new CashMovementUpdateRequest(CashMovementType.RETIRO,amount(1000),"Test"));
        cash.updateMovement(1L,1L,m.id(),new CashMovementUpdateRequest(CashMovementType.RETIRO,amount(1000),"Nota"));
        cash.close(1L,1L,new CashCloseRequest(amount(3500),"Faltante"));
        assertThat(db.queryForList("select tipo from alerta_admin order by accion_id",String.class))
                .containsExactly("DESCUENTO","ANULACIONES","RETIRO","DIFERENCIA");
        assertThat(db.queryForObject("select valor from alerta_admin where tipo='DIFERENCIA'",BigDecimal.class))
                .isEqualByComparingTo("-500");
    }

    @Test
    void auditCapturesPriceAndRollsBackWithProduct() {
        db.update("insert into alerta_config values (1,20,2,500,1000,20)");
        var auth = new TestingAuthenticationToken("test", null, "ROLE_ADMIN_EMPRESA");
        auth.setDetails(new JwtUserDetails(1L,1L,"principal","shared","SHARED","test","ADMIN_EMPRESA"));
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            var change = new ProductRequest("A", "Test", null, null, amount(0), amount(12000),
                    null, null, amount(10), amount(0), "UNIDAD", "IVA_10", null, true);
            String query = "select count(*) from auditoria_accion where empresa_id=1 and accion='Cambio de precio'";
            int count = db.queryForObject(query,Integer.class);
            new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(tx -> {
                products.update(1L,1L,change);
                assertThat(db.queryForObject(query,Integer.class)).isEqualTo(count+1);
                tx.setRollbackOnly();
            });
            assertThat(db.queryForObject(query,Integer.class)).isEqualTo(count);
            assertThat(db.queryForObject("select count(*) from alerta_admin",Integer.class)).isZero();
            products.update(1L,1L,change);
            assertThat(db.queryForObject("select valor from alerta_admin where tipo='PRECIO'",BigDecimal.class))
                    .isEqualByComparingTo("20");
            var row = db.queryForMap("select * from auditoria_accion where accion='Cambio de precio' order by id desc limit 1");
            assertThat(row.get("usuario_id")).isEqualTo(1L);
            assertThat(row.get("anterior").toString()).contains("Venta: 10000");
            assertThat(row.get("posterior").toString()).contains("Venta: 12000");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;

    @Test
    void productEditionCannotRestoreOldStock() {
        sell(1, 2, 20000, 0);
        products.update(1L, 1L, new ProductRequest("A", "Edited", null, null, amount(0), amount(10000),
                null, null, amount(10), amount(0), "UNIDAD", "IVA_10", null, true));
        stock(8);
    }

    @Test
    void summaryIncludesAllSalesOfTheDay() {
        db.update("""
                insert into venta(empresa_id, numero_operacion, fecha, subtotal, total, metodo_pago, estado, creado_por_usuario_id)
                select 1, 'sale-' || n, timestamp '2026-01-01 12:00', 100, 100, 'EFECTIVO', 'CONFIRMADA', 1
                from generate_series(1,501) n
                """);
        var summary = sales.getOperationalSummary(1L, "2026-01-01");
        assertThat(summary.confirmedCount()).isEqualTo(501);
        assertThat(summary.netOperationalTotal()).isEqualByComparingTo("50100");
    }

    @Test
    void twoCashiers() throws Exception {
        db.update("update suscripcion_plan set max_open_cash_sessions=2");
        db.update("insert into usuario(id,empresa_id,cedula,nombre_completo,password_hash,rol_codigo,estado) values(2,1,'test','test','test','ADMIN_EMPRESA','ACTIVO')");
        cash.open(1L, 2L, new CashOpenRequest(amount(0), null));
        var pool = Executors.newFixedThreadPool(2);
        try {
            var start = new CyclicBarrier(2);
            var a = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return sell(1, 4, 40000, 0); });
            var b = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return sell(2, 5, 50000, 0); });
            assertThat(a.get(15, TimeUnit.SECONDS).operationNumber()).isNotEqualTo(b.get(15, TimeUnit.SECONDS).operationNumber());
            stock(1);
            var results = pool.invokeAll(List.<Callable<Boolean>>of(() -> lastUnit(1, start), () -> lastUnit(2, start)), 15, TimeUnit.SECONDS);
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(true, false);
            stock(0);
        } finally {
            pool.shutdownNow();
        }
    }

    boolean lastUnit(long user, CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            sell(user, 1, 10000, 0);
            return true;
        } catch (IllegalArgumentException ex) {
            assertThat(ex).hasMessageContaining("Stock insuficiente");
            return false;
        }
    }
}

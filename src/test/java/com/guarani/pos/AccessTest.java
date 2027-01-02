package com.guarani.pos;

import com.guarani.pos.auth.dto.*;
import com.guarani.pos.auth.service.*;
import com.guarani.pos.company.dto.*;
import com.guarani.pos.company.service.ClientOnboardingService;
import com.guarani.pos.company.service.SubscriptionPayments;
import com.guarani.pos.product.service.ProductService;
import org.springframework.mock.web.MockMultipartFile;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import com.guarani.pos.shared.exception.ForbiddenOperationException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
class AccessTest extends PostgresTestBase {
    @Autowired JdbcTemplate db;
    @Autowired AuthService auth;
    @Autowired UserAdminService users;
    @Autowired ClientOnboardingService companies;
    @Autowired MockMvc http;
    @Autowired SubscriptionPayments payments;
    @Autowired ProductService products;

    private MockMultipartFile excel(String... codes) throws Exception {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(products.exportExcelTemplate()));
             var out = new ByteArrayOutputStream()) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getPhysicalNumberOfRows()).isOne();
            int line = 1;
            for (String code : codes) {
                var row = sheet.createRow(line++);
                row.createCell(0).setCellValue(code);
                row.createCell(1).setCellValue("Cuaderno");
                row.createCell(4).setCellValue(1200.50);
                row.createCell(5).setCellValue("3.500");
                row.createCell(8).setCellValue(5.25);
                row.createCell(9).setCellValue(0);
                row.createCell(12).setCellValue("000" + code);
            }
            book.write(out);
            return new MockMultipartFile("file", "productos.xlsx", "application/octet-stream", out.toByteArray());
        }
    }

    @Test
    void treasuryRequiresAdminAndScopesAccountIds() throws Exception {
        long id=company("bancos");
        company("otroban");
        String owner=countAdmin("bancos"), other=countAdmin("otroban");
        cashier(id);
        String path="/api/tesoreria";
        http.perform(get(path).header("Authorization",token("bancos"))).andExpect(status().isForbidden());
        http.perform(post(path+"/cuentas").header("Authorization",owner).contentType("application/json")
                .content("{\"name\":\"Local\",\"bank\":\"Banco\",\"opening\":100}")).andExpect(status().isOk());
        var account=db.queryForObject("select id from tesoreria_cuenta where empresa_id=?",Long.class,id);
        http.perform(get(path).header("Authorization",other)).andExpect(jsonPath("$.accounts").isEmpty());
        String body="""
                {"type":"INGRESO","target":%d,"amount":20,"description":"Aporte","requestId":"%s"}
                """.formatted(account,UUID.randomUUID());
        http.perform(post(path+"/movimientos").header("Authorization",other).contentType("application/json").content(body))
                .andExpect(status().is4xxClientError());
        http.perform(post(path+"/movimientos").header("Authorization",owner).contentType("application/json").content(body))
                .andExpect(status().isOk());
        http.perform(get(path+"/movimientos").param("account",account.toString()).header("Authorization",other))
                .andExpect(jsonPath("$.items").isEmpty());
        http.perform(get(path).header("Authorization",owner)).andExpect(jsonPath("$.total").value(120));
    }

    @Test
    void recurringExpensesAreScopedAndOnlyConfirmedPaymentsSpendBudget() throws Exception {
        long id = company("gastos");
        company("gastoajeno");
        String owner = countAdmin("gastos");
        String other = countAdmin("gastoajeno");
        String path = "/api/dashboard/finanzas";
        String notices = "/api/auditoria/notificaciones";
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        String report = path+"?month="+YearMonth.from(today);
        http.perform(post(path+"/categorias").header("Authorization",owner).contentType("application/json")
                .content("{\"name\":\"Internet\"}")).andExpect(status().isOk());
        http.perform(post(path+"/presupuesto").header("Authorization",owner).contentType("application/json")
                .content("{\"month\":\""+today.withDayOfMonth(1)+"\",\"amount\":100}")).andExpect(status().isOk());
        String template = """
                {"category":"INTERNET","description":"Fibra","amount":125,"start":"%s"}
                """.formatted(today);
        http.perform(post(path+"/recurrentes").header("Authorization",other).contentType("application/json").content(template))
                .andExpect(status().is4xxClientError());
        http.perform(post(path+"/recurrentes").header("Authorization",owner).contentType("application/json").content(template))
                .andExpect(status().isOk());
        http.perform(get(report).header("Authorization",owner)).andExpect(jsonPath("$.months[0].expenses").value(0))
                .andExpect(jsonPath("$.settings.recurring[0].paid").value(false));
        http.perform(get(notices).header("Authorization",owner)).andExpect(jsonPath("$.groups[?(@.kind=='GASTOS')]").isNotEmpty());
        var key=db.queryForObject("select id from gasto_recurrente where empresa_id=?",Long.class,id);
        String body = """
                {"category":"INTERNET","description":"Fibra","amount":125,"date":"%s","method":"BANCO","recurringId":%d,"requestId":"%s"}
                """;
        for (int i=0;i<2;i++) {
            http.perform(post(path+"/gastos").header("Authorization",owner).contentType("application/json")
                    .content(body.formatted(today,key,UUID.randomUUID())))
                    .andExpect(i==0 ? status().isOk() : status().is4xxClientError());
        }
        http.perform(get(notices).header("Authorization",owner))
                .andExpect(jsonPath("$.groups[?(@.kind=='PRESUPUESTO')]").isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@.kind=='GASTOS')]").isEmpty());
        var expense=db.queryForObject("select id from gasto_operativo where empresa_id=?",Long.class,id);
        http.perform(post(path+"/gastos/"+expense+"/anular").header("Authorization",owner)).andExpect(status().isOk());
        http.perform(get(notices).header("Authorization",owner))
                .andExpect(jsonPath("$.groups[?(@.kind=='PRESUPUESTO')]").isEmpty())
                .andExpect(jsonPath("$.groups[?(@.kind=='GASTOS')]").isNotEmpty());
    }

    @Test
    void operationalNotificationsUseCurrentBalancesAndLocalDates() throws Exception {
        long id = company("avisosops");
        company("otrosops");
        String owner = countAdmin("avisosops");
        String other = countAdmin("otrosops");
        cashier(id);
        String clerk = token("avisosops");
        String path = "/api/auditoria/notificaciones";
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        db.update("update empresa set licencia_vencimiento=? where id=?",today.plusDays(30),id);
        db.update("update suscripcion_empresa set status='ACTIVE',end_date=? where company_id=?",today.plusDays(31),id);
        db.update("delete from configuracion_facturacion where empresa_id=?",id);
        db.update("insert into configuracion_facturacion(empresa_id,document_type,timbrado_validity) values (?,'FISCAL_PRINTER',?)",
                id,today.minusDays(1).toString());
        db.update("""
                insert into producto(empresa_id,codigo,nombre,precio_venta,stock_actual,stock_minimo,activo)
                values (?,'A','Agotado',100,0,0,true),(?,'B','Bajo',100,5,5,true),(?,'C','Inactivo',100,0,1,false)
                """,id,id,id);
        var client = db.queryForObject("insert into cliente(empresa_id,nombre) values (?,'Ana') returning id",Long.class,id);
        for (int day : new int[]{-1,0,7,8}) {
            db.update("""
                    insert into pagare(empresa_id,cliente_id,numero_pagare,fecha_emision,fecha_vencimiento,monto,saldo,estado)
                    values (?,?,?,?,?,100,40,'PARCIAL')
                    """,id,client,"P"+day,today.minusDays(10),today.plusDays(day));
        }
        http.perform(get(path).header("Authorization",clerk)).andExpect(status().isForbidden());
        http.perform(get(path+"/COBROS").header("Authorization",clerk)).andExpect(status().isForbidden());
        http.perform(get(path+"/COBROS").header("Authorization",other)).andExpect(jsonPath("$.items").isEmpty());
        http.perform(get(path+"/STOCK").header("Authorization",owner))
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].kind").value("AGOTADO"));
        http.perform(get(path).header("Authorization",owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[?(@.kind=='COBRO_PROXIMO')].amount").value(org.hamcrest.Matchers.contains(80.0)))
                .andExpect(jsonPath("$.groups[?(@.kind=='LICENCIA')]").isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@.kind=='TIMBRADO')]").isNotEmpty());
        http.perform(get(path+"/COBROS").header("Authorization",owner))
                .andExpect(jsonPath("$.items.length()").value(3)).andExpect(jsonPath("$.items[0].kind").value("COBRO_VENCIDO"));
        db.update("update pagare set saldo=0, estado='PAGADO' where empresa_id=?",id);
        db.update("update producto set stock_actual=10 where empresa_id=?",id);
        db.update("update configuracion_facturacion set document_type='INTERNO' where empresa_id=?",id);
        db.update("update empresa set licencia_vencimiento=? where id=?",today.plusDays(31),id);
        http.perform(get(path).header("Authorization",owner)).andExpect(jsonPath("$.groups").isEmpty());
    }

    @Test
    void onlyAdminsCanConfigureAndReviewTheirOwnAlerts() throws Exception {
        long id = company("avisos");
        company("otrosavisos");
        String owner = countAdmin("avisos");
        String other = countAdmin("otrosavisos");
        cashier(id);
        String clerk = token("avisos");
        String path = "/api/auditoria/alertas";
        String config = """
                {"discount":30,"cancellations":2,"difference":100,"withdrawal":700,"price":10}
                """;
        http.perform(get(path).header("Authorization",clerk)).andExpect(status().isForbidden());
        http.perform(put(path+"/limites").header("Authorization",clerk).contentType("application/json").content(config))
                .andExpect(status().isForbidden());
        http.perform(put(path+"/limites").header("Authorization",owner).contentType("application/json")
                .content(config.replace("30","101"))).andExpect(status().is4xxClientError());
        http.perform(put(path+"/limites").header("Authorization",owner).contentType("application/json").content(config))
                .andExpect(status().isOk());
        http.perform(get(path+"/limites").header("Authorization",other)).andExpect(jsonPath("$.discount").value(20));
        Long key = db.queryForObject("""
                insert into auditoria_accion(empresa_id,usuario_id,nombre,rol,accion,referencia,posterior)
                values (?,?,'Ana','CAJERO','Movimiento de caja','Turno #5','Retiro: 700') returning id
                """,Long.class,id,adminId(id));
        db.update("insert into alerta_admin(accion_id,empresa_id,tipo,valor,umbral) values (?,?,'RETIRO',700,700)",key,id);
        http.perform(get(path).header("Authorization",other)).andExpect(jsonPath("$.items").isEmpty());
        String review = path+"/"+key+"/revisar";
        http.perform(post(review).header("Authorization",other)).andExpect(status().is4xxClientError());
        http.perform(post(review).header("Authorization",clerk)).andExpect(status().isForbidden());
        http.perform(get(path+"/pendientes").header("Authorization",owner)).andExpect(content().string("1"));
        http.perform(post(review).header("Authorization",owner)).andExpect(status().isOk());
        http.perform(post(review).header("Authorization",owner)).andExpect(status().is4xxClientError());
        http.perform(get(path).header("Authorization",owner)).andExpect(jsonPath("$.items").isEmpty());
        http.perform(get(path+"?reviewed=true").header("Authorization",owner))
                .andExpect(jsonPath("$.items[0].reviewer").isNotEmpty());
    }

    @Test
    void auditIsPrivateToCompanyAdmins() throws Exception {
        long id = company("auditor");
        company("ajenaa");
        String owner = countAdmin("auditor");
        String other = countAdmin("ajenaa");
        cashier(id);
        String path = "/api/auditoria";
        db.update("""
                insert into auditoria_accion(empresa_id,usuario_id,nombre,rol,accion,referencia,posterior,fecha)
                select ?,1,'Ana','CAJERO','Cobro a cliente','Pago '||n,'Saldo: 0','2026-01-02 01:00:00+00'
                from generate_series(1,31) n
                """, id);
        http.perform(get(path).header("Authorization",token("auditor"))).andExpect(status().isForbidden());
        http.perform(get(path).header("Authorization",other)).andExpect(jsonPath("$.items").isEmpty());
        http.perform(get(path).header("Authorization",owner).param("q","ana").param("to","2026-01-01"))
                .andExpect(jsonPath("$.items.length()").value(30)).andExpect(jsonPath("$.more").value(true));
        http.perform(get(path).header("Authorization",owner).param("from","2026-01-02"))
                .andExpect(jsonPath("$.items").isEmpty());
        http.perform(get(path).header("Authorization",owner).param("action","Venta anulada"))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void financialDashboardRestrictsExpensesToOwningAdmins() throws Exception {
        long id = company("finanzas");
        company("finajena");
        String owner = countAdmin("finanzas");
        String other = countAdmin("finajena");
        cashier(id);
        String clerk = token("finanzas");
        String path = "/api/dashboard/finanzas";
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        String url = path+"?month="+java.time.YearMonth.from(today);
        String expense = """
                {"category":"ALQUILER","description":"Local","amount":12000,"date":"%s","requestId":"%s"}
                """.formatted(today,java.util.UUID.randomUUID());
        http.perform(get(url).header("Authorization",clerk)).andExpect(status().isForbidden());
        http.perform(post(path+"/gastos").header("Authorization",clerk).contentType("application/json").content(expense))
                .andExpect(status().isForbidden());
        for(int i=0;i<2;i++)
            http.perform(post(path+"/gastos").header("Authorization",owner).contentType("application/json").content(expense))
                    .andExpect(status().isOk());
        http.perform(get(url).header("Authorization",owner)).andExpect(jsonPath("$.months[0].result").value(-12000))
                .andExpect(jsonPath("$.months[0].flow").value(-12000)).andExpect(jsonPath("$.expenses.length()").value(1));
        http.perform(get(url).header("Authorization",other)).andExpect(jsonPath("$.expenses").isEmpty());
        var key = db.queryForObject("select id from gasto_operativo where empresa_id=?",Long.class,id);
        String cancel = path+"/gastos/"+key+"/anular";
        http.perform(post(cancel).header("Authorization",other)).andExpect(status().is4xxClientError());
        http.perform(post(cancel).header("Authorization",owner)).andExpect(status().isOk());
        http.perform(get(url).header("Authorization",owner)).andExpect(jsonPath("$.months[0].flow").value(0));
        http.perform(get("/api/auditoria").header("Authorization",owner).param("q","Gasto #"+key))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].action").value("Gasto anulado"))
                .andExpect(jsonPath("$.items[1].action").value("Gasto registrado"));
    }

    @Test
    void collectionPromisesFollowRealPaymentsAndRefinanceOnlyOutstanding() throws Exception {
        long id = company("cobranza");
        company("ajena");
        String admin = countAdmin("cobranza");
        String other = countAdmin("ajena");
        cashier(id);
        String clerk = token("cobranza");
        var client = db.queryForObject("insert into cliente(empresa_id,nombre) values (?,'Ana') returning id",Long.class,id);
        var note = db.queryForObject("""
                insert into pagare(empresa_id,cliente_id,numero_pagare,fecha_emision,fecha_vencimiento,monto,saldo,estado)
                values (?,?,'A',current_date-20,current_date-10,100,100,'PENDIENTE') returning id
                """,Long.class,id,client);
        String path = "/api/cobranzas/"+note;
        var date = java.time.LocalDate.now().plusDays(10);
        String promise = """
                {"type":"COMPROMISO","detail":"Llamada","date":"%s","amount":40,"expectedBalance":100}
                """.formatted(date);
        http.perform(post(path).header("Authorization",other).contentType("application/json").content(promise))
                .andExpect(status().is4xxClientError());
        http.perform(post(path).header("Authorization",clerk).contentType("application/json").content(promise))
                .andExpect(status().isOk());
        http.perform(get("/api/cobranzas").header("Authorization",other)).andExpect(jsonPath("$").isEmpty());
        for (int n=1; n<=2; n++) {
            http.perform(post("/api/pagares/"+note+"/payments").header("Authorization",clerk).contentType("application/json")
                    .content("{\"amount\":20,\"paymentMethod\":\"TRANSFERENCIA\"}")).andExpect(status().isOk());
            var result = http.perform(get("/api/cobranzas").header("Authorization",admin)).andExpect(status().isOk());
            if (n==1) result.andExpect(jsonPath("$[0].closed").isEmpty());
            else result.andExpect(jsonPath("$[0].closed").value("CUMPLIDO"));
        }
        String body = """
                {"count":3,"frequency":"MENSUAL","first":"%s","reason":"Nuevo acuerdo","expectedBalance":60}
                """.formatted(date);
        String url = path+"/refinanciar";
        http.perform(post(url).header("Authorization",clerk).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(body))
                .andExpect(status().isOk());
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(body))
                .andExpect(status().is4xxClientError());
        http.perform(get("/api/pagares/resumen").header("Authorization",admin))
                .andExpect(jsonPath("$.balance").value(60)).andExpect(jsonPath("$.overdue").value(0));
        http.perform(get("/api/pagares/auditoria?status=REFINANCIADO").header("Authorization",admin))
                .andExpect(jsonPath("$[0].payments.length()").value(2));
        assertThat(db.queryForObject("select count(*) from pagare where refinanciado_de=?",Integer.class,note)).isEqualTo(3);
    }

    @Test
    void onlyOwningAdminSetsLimitsAndOverdueIncludesOlderNotes() throws Exception {
        long company = company("cartera");
        company("carteraotra");
        String admin = countAdmin("cartera");
        String other = countAdmin("carteraotra");
        cashier(company);
        String clerk = token("cartera");
        var client = db.queryForObject("insert into cliente(empresa_id,nombre) values (?,'Cliente') returning id", Long.class,company);
        String path = "/api/pagares/credito/" + client;
        String limit = "{\"amount\":500}";
        http.perform(put(path).header("Authorization",clerk).contentType("application/json").content(limit))
                .andExpect(status().isForbidden());
        http.perform(put(path).header("Authorization",other).contentType("application/json").content(limit))
                .andExpect(status().is4xxClientError());
        http.perform(put(path).header("Authorization",admin).contentType("application/json").content(limit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(500));
        db.update("""
                insert into pagare(empresa_id,cliente_id,numero_pagare,fecha_emision,fecha_vencimiento,monto,saldo,estado)
                select ?,?,'T-'||n,current_date-40-n,current_date-10,10,10,'PENDIENTE' from generate_series(1,22) n
                """,company,client);
        http.perform(get(path).header("Authorization",clerk)).andExpect(jsonPath("$.available").value(280));
        http.perform(get("/api/pagares/auditoria?status=VENCIDO").header("Authorization",admin))
                .andExpect(jsonPath("$.length()").value(22));
        http.perform(get("/api/pagares/resumen").header("Authorization",admin))
                .andExpect(jsonPath("$.overdue").value(220));
    }

    @Test
    void payablesIncludePartialBalancesAndSeparateDueDates() throws Exception {
        long id = company("cuentas");
        company("otracuentas");
        String admin = countAdmin("cuentas");
        String other = countAdmin("otracuentas");
        cashier(id);
        Long supplier = db.queryForObject("insert into proveedor(empresa_id,name) values (?,'Mayorista') returning id", Long.class,id);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        for (int day : new int[]{-1,0,7,8,15,16,30,31,99}) {
            db.update("""
                    insert into compra(empresa_id,proveedor_id,creado_por_usuario_id,invoice_number,purchase_date,due_date,
                    status,purchase_type,receipt_status,payment_condition,total,balance)
                    select ?,?,id,?,?,?,'PENDIENTE','DIRECTA','RECIBIDA_TOTAL','CREDITO',100,100
                    from usuario where empresa_id=? limit 1
                    """,id,supplier,"FC"+day,today.minusDays(2),day==99 ? null : today.plusDays(day),id);
        }
        String summary = "/api/compras/resumen";
        http.perform(get("/api/auditoria/notificaciones/PAGOS").header("Authorization",admin))
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].kind").value("PAGO_VENCIDO"))
                .andExpect(jsonPath("$.items[3].kind").value("PAGO_SIN_FECHA"));
        http.perform(get(summary).header("Authorization",other)).andExpect(jsonPath("$.payableTotal").value(0));
        http.perform(get(summary).header("Authorization",token("cuentas"))).andExpect(status().isForbidden());
        http.perform(get(summary).header("Authorization",admin)).andExpect(jsonPath("$.overdue").value(100))
                .andExpect(jsonPath("$.due7").value(200)).andExpect(jsonPath("$.due15").value(400))
                .andExpect(jsonPath("$.due30").value(600)).andExpect(jsonPath("$.undated").value(100))
                .andExpect(jsonPath("$.payableTotal").value(900));
        Long purchase = db.queryForObject("select id from compra where empresa_id=? and invoice_number='FC7'",Long.class,id);
        String url = "/api/compras/"+purchase+"/pagos";
        String payment = "{\"method\":\"TRANSFERENCIA\",\"amount\":40}";
        Long planId = db.queryForObject("select plan_id from suscripcion_empresa where company_id=?",Long.class,id);
        Boolean allowed = db.queryForObject("select allow_bancard_qr from suscripcion_plan where id=?",Boolean.class,planId);
        db.update("update suscripcion_plan set allow_bancard_qr=false where id=?",planId);
        try {
            http.perform(post(url).header("Authorization",admin).contentType("application/json")
                    .content(payment.replace("TRANSFERENCIA","BANCARD_QR"))).andExpect(status().is4xxClientError());
        } finally {
            db.update("update suscripcion_plan set allow_bancard_qr=? where id=?",allowed,planId);
        }
        http.perform(post(url).header("Authorization",other).contentType("application/json").content(payment))
                .andExpect(status().is4xxClientError());
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(payment))
                .andExpect(jsonPath("$.status").value("PARCIAL"));
        http.perform(get(summary).header("Authorization",admin)).andExpect(jsonPath("$.due7").value(160))
                .andExpect(jsonPath("$.pendingCount").value(9));
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(payment.replace("40","61")))
                .andExpect(status().is4xxClientError());
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(payment.replace("40","60")))
                .andExpect(jsonPath("$.status").value("PAGADO"));
        http.perform(get(summary).header("Authorization",admin)).andExpect(jsonPath("$.due7").value(100))
                .andExpect(jsonPath("$.pendingCount").value(8));
    }

    @Test
    void ranksSuppliersByLatestPurchaseNotHistoricalMinimum() throws Exception {
        long company = company("precios");
        String admin = countAdmin("precios");
        products.importFromExcel(company, adminId(company), excel("001"), true);
        Long product = db.queryForObject("select id from producto where empresa_id=? and codigo='001'",Long.class,company);
        db.update("update producto set stock_minimo=6, stock_actual=1 where id=?",product);
        Long a = db.queryForObject("insert into proveedor(empresa_id,name) values (?,'A') returning id", Long.class,company);
        Long b = db.queryForObject("insert into proveedor(empresa_id,name) values (?,'B') returning id", Long.class,company);
        for (int cost : new int[]{300,100,200}) {
            Long purchase = db.queryForObject("""
                    insert into compra(empresa_id,proveedor_id,creado_por_usuario_id,invoice_number,purchase_date,status,
                    purchase_type,receipt_status,payment_condition)
                    select ?,?,id,?,date '2026-01-01' + ?,'PENDIENTE','DIRECTA','RECIBIDA','CREDITO'
                    from usuario where empresa_id=? limit 1 returning id
                    """,Long.class,company,cost==200 ? b : a,"F-"+cost,cost/100,company);
            db.update("""
                    insert into compra_detalle(compra_id,producto_id,product_code,product_name,quantity,cost_price,subtotal,received_quantity)
                    values (?,?,'001','Prueba',1,?,?,1)
                    """,purchase,product,cost,cost);
        }
        http.perform(get("/api/compras/precios/"+product).header("Authorization",admin))
                .andExpect(jsonPath("$.prices.length()").value(2))
                .andExpect(jsonPath("$.prices[0].supplierName").value("B"))
                .andExpect(jsonPath("$.prices[1].cost").value(300))
                .andExpect(jsonPath("$.history[2].price.cost").value(100));
        http.perform(get("/api/compras/reposicion").header("Authorization",admin))
                .andExpect(jsonPath("$[0].prices[0].cost").value(200));
    }

    @Test
    void replenishmentAccountsForOpenOrdersAndDoesNotReceiveStock() throws Exception {
        long company = company("restock");
        long other = company("restockother");
        String admin = countAdmin("restock");
        String foreign = countAdmin("restockother");
        cashier(company);
        products.importFromExcel(company, adminId(company), excel("001","002","003"), true);
        var supplier = db.queryForObject("insert into proveedor(empresa_id,name) values (?,'Proveedor') returning id", Long.class,company);
        Long product = db.queryForObject("select id from producto where empresa_id=? and codigo='001'",Long.class,company);
        db.update("update producto set stock_minimo=0 where empresa_id=?",company);
        db.update("update producto set stock_minimo=6, stock_actual=5.25 where id=?",product);
        db.update("update producto set stock_minimo=12, activo=false where empresa_id=? and codigo='003'",company);
        String path = "/api/compras/reposicion";
        http.perform(get("/api/dashboard/summary").header("Authorization",admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lowStockCount").value(1))
                .andExpect(jsonPath("$.replenishmentCount").value(1));
        http.perform(get(path).header("Authorization",token("restock"))).andExpect(status().isForbidden());
        http.perform(get(path).header("Authorization",foreign)).andExpect(jsonPath("$.length()").value(0));
        http.perform(get(path).header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].suggested").value(6.75));
        String body = """
                {"supplierId":%d,"number":"001-001-0000001","lines":[
                 {"productId":%d,"expectedSuggestion":6.75,"quantity":6.75,"costPrice":1000}]}
                """.formatted(supplier, product);
        http.perform(post(path).header("Authorization",foreign).contentType("application/json").content(body))
                .andExpect(status().is4xxClientError());
        http.perform(post(path).header("Authorization",admin).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.purchaseType").value("ORDEN"))
                .andExpect(jsonPath("$.receiptStatus").value("PENDIENTE")).andExpect(jsonPath("$.paidAmount").value(0))
                .andExpect(jsonPath("$.total").value(6750));
        assertThat(db.queryForObject("select stock_actual from producto where id=?", Double.class, product)).isEqualTo(5.25);
        http.perform(post(path).header("Authorization",admin).contentType("application/json")
                .content(body.replace("0000001","0000002"))).andExpect(status().is4xxClientError());
        http.perform(get(path).header("Authorization",admin)).andExpect(jsonPath("$[0].suggested").value(0));
        http.perform(get("/api/dashboard/summary").header("Authorization",admin))
                .andExpect(jsonPath("$.lowStockCount").value(1)).andExpect(jsonPath("$.replenishmentCount").value(0));
        String prices = "/api/compras/precios/" + product;
        http.perform(get(prices).header("Authorization",admin)).andExpect(jsonPath("$.history").isEmpty());
        db.update("update compra set receipt_status='RECIBIDA_PARCIAL' where empresa_id=?",company);
        db.update("update compra_detalle set received_quantity=2 where producto_id=?",product);
        http.perform(get(path).header("Authorization",admin)).andExpect(jsonPath("$[0].incoming").value(4.75))
                .andExpect(jsonPath("$[0].suggested").value(2))
                .andExpect(jsonPath("$[0].prices[0].supplierName").value("Proveedor"));
        http.perform(get(prices).header("Authorization",token("restock"))).andExpect(status().isForbidden());
        http.perform(get(prices).header("Authorization",foreign)).andExpect(jsonPath("$.history").isEmpty())
                .andExpect(jsonPath("$.prices").isEmpty());
        http.perform(get(prices).header("Authorization",admin)).andExpect(jsonPath("$.history[0].received").value(2))
                .andExpect(jsonPath("$.prices[0].cost").value(1000));
        db.update("update proveedor set active=false where id=?",supplier);
        http.perform(get(prices).header("Authorization",admin)).andExpect(jsonPath("$.history[0].active").value(false))
                .andExpect(jsonPath("$.prices").isEmpty());
        db.update("update compra set status='ANULADA' where empresa_id=?",company);
        http.perform(get(prices).header("Authorization",admin)).andExpect(jsonPath("$.history").isEmpty());
        http.perform(get(path).header("Authorization",admin)).andExpect(jsonPath("$[0].suggested").value(6.75));
    }

    @Test
    void physicalCountsRequireIndependentApprovalAndCurrentStock() throws Exception {
        long company = company("counts");
        long other = company("countsother");
        users.create(company, new UserAdminRequest("703", "Depósito", "Password42", "0188", "DEPOSITO", true));
        String worker = "Bearer " + auth.quickPin(new QuickPinRequest("counts", "0188"), "local").token();
        String admin = countAdmin("counts");
        String foreign = countAdmin("countsother");
        cashier(other);
        products.importFromExcel(company, adminId(company), excel("001"), true);
        Long product = db.queryForObject("select id from producto where empresa_id=?", Long.class, company);
        String url = "/api/inventario/conteos";
        String body = """
                {"productId":%d,"expected":5.25,"actual":0,"note":"Recuento"}
                """.formatted(product);
        http.perform(get(url).header("Authorization",token("countsother"))).andExpect(status().isForbidden());
        http.perform(post(url).header("Authorization",admin).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        http.perform(post(url).header("Authorization",worker).contentType("application/json")
                .content(body.replace("actual\":0","actual\":-1"))).andExpect(status().is4xxClientError());
        for (int i=0; i<3; i++) {
            http.perform(post(url).header("Authorization",worker).contentType("application/json").content(body))
                    .andExpect(status().isOk());
            http.perform(post(url).header("Authorization",worker).contentType("application/json").content(body))
                    .andExpect(status().is4xxClientError());
            http.perform(get(url).header("Authorization",foreign)).andExpect(jsonPath("$.length()").value(0));
            http.perform(get(url).header("Authorization",admin)).andExpect(jsonPath("$[0].expected").value(5.25));
            assertThat(db.queryForObject("select stock_actual from producto where id=?",Double.class,product)).isEqualTo(5.25);
            long id = db.queryForObject("select id from inventario_conteo where empresa_id=? and estado='PENDIENTE'",
                    Long.class,company);
            String review = url + "/" + id + "/revision";
            String approve = "{\"approve\":true}";
            for (String invalid : java.util.List.of(worker,foreign)) {
                http.perform(post(review).header("Authorization",invalid).contentType("application/json").content(approve))
                        .andExpect(status().is4xxClientError());
            }
            if (i==0) {
                db.update("update producto set stock_actual=3 where id=?",product);
                db.update("update producto set stock_actual=5.25 where id=?",product);
                assertThat(db.queryForObject("select estado from inventario_conteo where id=?",String.class,id))
                        .isEqualTo("DESACTUALIZADO");
            } else {
                http.perform(post(review).header("Authorization",admin).contentType("application/json")
                        .content(i==1 ? "{\"approve\":false,\"reason\":\"Verificar\"}" : approve))
                        .andExpect(status().isOk());
            }
            http.perform(post(review).header("Authorization",admin).contentType("application/json").content(approve))
                    .andExpect(status().is4xxClientError());
        }
        assertThat(db.queryForObject("select stock_actual from producto where id=?",Double.class,product)).isZero();
        assertThat(db.queryForObject("select count(movimiento_id) from inventario_conteo where empresa_id=?",Integer.class,company)).isOne();
        http.perform(post(url).header("Authorization",worker).contentType("application/json").content(body.replace("5.25","0")))
                .andExpect(status().isOk());
        http.perform(get(url+"?history=true").header("Authorization",admin))
                .andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$[0].status").value("COINCIDE"));
    }

    private String countAdmin(String code) throws Exception {
        var login = auth.login(new LoginRequest(code, "100", "Temporary42"), "local");
        String response = http.perform(post("/api/auth/change-temporary-password")
                .header("Authorization", "Bearer " + login.token()).contentType("application/json")
                .content("{\"newPassword\":\"ChangedProfile42\"}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("token").asText();
    }

    @Test
    void warehouseReceivesOnlyPendingStockWithoutFinancialAccess() throws Exception {
        long id = company("warehouse");
        long other = company("warehouseother");
        var worker = users.create(id, new UserAdminRequest("701", "Depósito", "Password42", "0186", "DEPOSITO", true));
        users.create(other, new UserAdminRequest("702", "Otro", "Password42", "0187", "DEPOSITO", true));
        assertThat(auth.login(new LoginRequest("warehouse", "701", "Password42"), "local").role()).isEqualTo("DEPOSITO");
        String token = "Bearer " + auth.quickPin(new QuickPinRequest("warehouse", "0186"), "local").token();
        String foreign = "Bearer " + auth.quickPin(new QuickPinRequest("warehouseother", "0187"), "local").token();
        products.importFromExcel(id, adminId(id), excel("001"), true);
        var product = db.queryForObject("select id from producto where empresa_id=?", Long.class, id);
        var supplier = db.queryForObject("insert into proveedor(empresa_id,name) values (?,'Prueba') returning id", Long.class,id);
        var order = db.queryForObject("""
                insert into compra(empresa_id,proveedor_id,creado_por_usuario_id,invoice_number,purchase_date,status,
                purchase_type,receipt_status,payment_condition) values (?,?,?,'OC-1',current_date,'PENDIENTE',
                'ORDEN','PENDIENTE','CREDITO') returning id
                """,Long.class,id,supplier,worker.id());
        var line = db.queryForObject("""
                insert into compra_detalle(compra_id,producto_id,product_code,product_name,quantity,cost_price,subtotal)
                values (?,?,'001','Prueba',4,200,800) returning id
                """,Long.class,order,product);
        for (var path : java.util.List.of("ventas", "caja", "config/billing", "compras", "usuarios", "clientes",
                "comisiones", "productos", "productos/catalogo", "presupuestos/caja", "dashboard")) {
            http.perform(get("/api/" + path).header("Authorization", token)).andExpect(status().isForbidden());
        }
        http.perform(post("/api/inventario/ajustes").header("Authorization", token)).andExpect(status().isForbidden());
        http.perform(get("/api/inventario/resumen").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.inventoryValue").doesNotHaveJsonPath());
        http.perform(get("/api/inventario/productos").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].costPrice").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].totalValue").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].salePrice").doesNotHaveJsonPath());
        http.perform(get("/api/deposito/pendientes").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].ordered").value(4))
                .andExpect(jsonPath("$[0].costPrice").doesNotHaveJsonPath());
        http.perform(get("/api/deposito/pendientes").header("Authorization", foreign))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        String url = "/api/deposito/" + order + "/recibir";
        String body = """
                {"lineId":%d,"quantity":2,"expectedReceived":0}
                """.formatted(line);
        http.perform(post(url).header("Authorization", foreign).contentType("application/json").content(body))
                .andExpect(status().is4xxClientError());
        http.perform(post(url).header("Authorization", token).contentType("application/json").content(body))
                .andExpect(status().isOk());
        http.perform(post(url).header("Authorization", token).contentType("application/json").content(body))
                .andExpect(status().is4xxClientError());
        String rest = body.replace("Received\":0", "Received\":2");
        http.perform(post(url).header("Authorization", token).contentType("application/json").content(rest.replace("quantity\":2","quantity\":3")))
                .andExpect(status().is4xxClientError());
        http.perform(post(url).header("Authorization", token).contentType("application/json").content(rest))
                .andExpect(status().isOk());
        http.perform(get("/api/deposito/pendientes").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        http.perform(get("/api/inventario/movimientos").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].createdByName").value("Depósito"));
        assertThat(db.queryForObject("select stock_actual from producto where id=?", Double.class,product)).isEqualTo(9.25);
    }

    @Test
    void sellerCanQuoteButCannotChargeOrSeeCosts() throws Exception {
        long id = company("seller");
        long other = company("sellerother");
        var seller = users.create(id, new UserAdminRequest("301", "Vendedor", "Password42", "0185", "VENDEDOR", true));
        var login = auth.login(new LoginRequest("seller", "301", "Password42"), "local");
        assertThat(login.role()).isEqualTo("VENDEDOR");
        String token = "Bearer " + auth.quickPin(new QuickPinRequest("seller", "0185"), "local").token();
        assertThatThrownBy(() -> auth.quickPin(new QuickPinRequest("sellerother", "0185"), "local"))
                .isInstanceOf(RuntimeException.class);
        products.importFromExcel(id, adminId(id), excel("001"), true);
        products.importFromExcel(other, adminId(other), excel("002"), true);
        http.perform(get("/api/auth/me/permissions").header("Authorization", "Bearer " + login.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.permissions", org.hamcrest.Matchers.containsInAnyOrder(
                        "CATALOGO_VER","CLIENTE_VER","CLIENTE_CREAR","PRESUPUESTO_CREAR","PRESUPUESTO_VER_PROPIOS")));
        http.perform(get("/api/productos/catalogo").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].precioCosto").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].stockActual").value(5.25));
        for (var url : new String[]{"/api/productos", "/api/productos/1", "/api/dashboard/summary",
                "/api/admin/clientes", "/api/usuarios", "/api/ventas", "/api/caja", "/api/config/billing",
                "/api/common/parameters?groupCode=SECURITY_ACCESS"}) {
            http.perform(get(url).header("Authorization", token)).andExpect(status().isForbidden());
        }
        for (var url : new String[]{"/api/ventas", "/api/productos", "/api/presupuestos/1/convertir"}) {
            http.perform(post(url).header("Authorization", token)).andExpect(status().isForbidden());
        }
        http.perform(get("/api/comisiones").header("Authorization", token)).andExpect(status().isForbidden());
        http.perform(post("/api/clientes/padron").header("Authorization", token).contentType("application/json")
                .content("{\"numero\":\"1234567\"}")).andExpect(status().isForbidden());
        http.perform(post("/api/clientes/dnit").header("Authorization", token).contentType("application/json")
                .content("{\"numero\":\"1234567\"}")).andExpect(status().isForbidden());
        http.perform(post("/api/clientes").header("Authorization", token).contentType("application/json")
                .content("{\"nombre\":\"Prueba\",\"documento\":\"123123\",\"activo\":true}"))
                .andExpect(status().isOk());
        String quote = """
                {"items":[{"productId":%d,"quantity":1,"discountAmount":0}]}
                """.formatted(products.findAll(id,"").get(0).id());
        http.perform(post("/api/presupuestos").header("Authorization", token).contentType("application/json")
                .content(quote.replace("Amount\":0","Amount\":5"))).andExpect(status().isForbidden());
        http.perform(post("/api/presupuestos").header("Authorization", token).contentType("application/json")
                .content(quote)).andExpect(status().isOk());
        http.perform(get("/api/presupuestos").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        Long budgetId = db.queryForObject("select id from presupuesto where empresa_id=?", Long.class, id);
        http.perform(post("/api/presupuestos/" + budgetId + "/enviar").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EN_CAJA"));
        http.perform(get("/api/presupuestos/caja").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        http.perform(post("/api/presupuestos/" + budgetId + "/cobrar/" + UUID.randomUUID())
                .header("Authorization", token)).andExpect(status().isForbidden());
        users.changeStatus(id, seller.id(), false);
        http.perform(get("/api/productos/catalogo").header("Authorization", token)).andExpect(status().isUnauthorized());
        users.create(id, new UserAdminRequest("302", "Segundo", "Password42", "0186", "VENDEDOR", true));
        String second = "Bearer " + auth.quickPin(new QuickPinRequest("seller", "0186"), "local").token();
        http.perform(get("/api/presupuestos").header("Authorization", second))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @Test
    void importsFiveHundredProductsInBatches() throws Exception {
        long id = company("bulk");
        String[] codes = java.util.stream.IntStream.range(0, 500).mapToObj(Integer::toString).toArray(String[]::new);
        assertThat(products.importFromExcel(id, adminId(id), excel(codes), true).importedCount()).isEqualTo(500);
        assertThat(products.findAll(id, "")).hasSize(500);
        var product = products.findByBarcode(id, "000499");
        assertThat(product.qrContenido()).endsWith("/" + product.id() + "/qr-view");
    }

    @Test
    void previewAndConfirmationAreScopedAndAtomic() throws Exception {
        long first = company("catalogone");
        long second = company("catalogtwo");
        var duplicates = products.importFromExcel(first, adminId(first), excel("AB", "ab", ""), true);
        assertThat(duplicates.importedCount()).isZero();
        assertThat(duplicates.rows().get(1).line()).isEqualTo(3);
        assertThat(duplicates.rows().get(1).error()).contains("repetido");
        assertThat(duplicates.rows().get(2).error()).contains("codigo");
        var file = excel("001", "002");
        var preview = products.importFromExcel(first, adminId(first), file, false);
        assertThat(preview.rows()).hasSize(2);
        assertThat(products.findAll(first, "")).isEmpty();
        assertThat(products.importFromExcel(first, adminId(first), excel("002"), true).importedCount()).isOne();
        assertThat(products.importFromExcel(first, adminId(first), file, true).importedCount()).isZero();
        assertThat(products.findAll(first, "")).hasSize(1);
        assertThat(products.importFromExcel(second, adminId(second), file, true).importedCount()).isEqualTo(2);
        var product = products.findByBarcode(second, "000001");
        assertThat(product.codigo()).isEqualTo("001");
        assertThat(product.precioCosto()).isEqualByComparingTo("1200.50");
        assertThat(product.precioVenta()).isEqualByComparingTo("3500");
        assertThat(product.stockActual()).isEqualByComparingTo("5.25");
    }

    @Test
    void paymentWithoutExtensionAndCalendarRenewal() {
        String role = "SUPER_ADMIN";
        long id = company("calendar");
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var due = LocalDate.of(today.getYear() + 1, 1, 31);
        db.update("update empresa set licencia_vencimiento=? where id=?", due, id);
        db.update("update suscripcion_empresa set end_date=? where company_id=?", due, id);
        var cash = new SubscriptionPayments.Request(UUID.randomUUID(), today, 40000L,
                SubscriptionPayments.Method.EFECTIVO, "cash001", 0, due, "BASIC");
        assertThat(payments.record(role, "principal", 1, id, cash).newDueDate()).isEqualTo(due);
        assertThat(companies.getLicenseHistory(role, "principal", id)).isEmpty();
        var renewal = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref002", 1, due, "BASIC");
        var next = payments.record(role, "principal", 1, id, renewal).newDueDate();
        assertThat(next).isEqualTo(YearMonth.of(due.getYear(), 2).atEndOfMonth());
        assertThat(db.queryForObject("select end_date from suscripcion_empresa where company_id=?",
                java.time.LocalDate.class, id)).isEqualTo(next);
        assertThat(payments.estimates(role, "principal")).contains(new SubscriptionPayments.Estimate(id, "BASIC", 120000));
        var stale = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref003", 1, due, "BASIC");
        assertThatThrownBy(() -> payments.record(role, "principal", 1, id, stale))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(payments.list(role, "principal", null, id)).hasSize(2);
    }

    @Test
    void paidRenewalsAreAtomicAndRestricted() {
        String role = "SUPER_ADMIN";
        long id = company("renewal");
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var expired = today.minusDays(10);
        db.update("update empresa set licencia_vencimiento=? where id=?", expired, id);
        var req = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref001", 1, expired, "BASIC");
        assertThatThrownBy(() -> payments.record(role, "renewal", 1, id, req))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.list("CAJERO", "principal", null, id))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.record(role, "principal", 1, 1, req))
                .isInstanceOf(IllegalArgumentException.class);
        companies.suspendClient(role, "principal", id);
        var result = payments.record(role, "principal", 1, id, req);
        assertThat(result.newDueDate()).isEqualTo(today.plusMonths(1));
        assertThat(payments.record(role, "principal", 1, id, req)).isEqualTo(result);
        assertThat(payments.list(role, "principal", null, id)).containsExactly(result);
        assertThat(payments.list(role, "principal", YearMonth.from(today), null)).contains(result);
        var duplicate = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "REF001", 1, result.newDueDate(), "BASIC");
        assertThatThrownBy(() -> payments.record(role, "principal", 1, id, duplicate))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(companies.getLicenseHistory(role, "principal", id)).hasSize(1);
        assertThat(db.queryForObject("select estado from empresa where id=?", String.class, id)).isEqualTo("SUSPENDIDA");
    }

    private long adminId(long company) {
        return db.queryForObject("select id from usuario where empresa_id=? and cedula='100'",Long.class,company);
    }

    long company(String code) {
        return companies.create("SUPER_ADMIN", "principal", new ClientOnboardingRequest(
                code, code, null, "BASIC", "100", "Administrador", "Temporary42")).companyId();
    }

    UserAdminResponse cashier(long company) {
        return users.create(company, new UserAdminRequest("200", "Cajero", "Password42", "0256", "CAJERO", true));
    }

    String token(String tenant) {
        return "Bearer " + auth.quickPin(new QuickPinRequest(tenant, "0256"), "local").token();
    }

    @Test
    void onlyOwnerCanManageSaas() {
        assertThatThrownBy(() -> companies.findAll("ADMIN_EMPRESA", "principal"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.estimates("ADMIN_EMPRESA", "principal"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> companies.findAll("SUPER_ADMIN", "otro"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> users.create(1L, new UserAdminRequest(
                "900", "Otro", "Password42", null, "SUPER_ADMIN", true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> users.changeStatus(1L, 1L, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customerSearchAndPinIsolation() throws Exception {
        long first = company("first");
        long second = company("second");
        var employee = cashier(first);
        cashier(second);
        assertThat(employee.hasQuickPin()).isTrue();
        assertThat(db.queryForObject("select count(distinct quick_pin) from usuario where empresa_id in (?, ?) and length(quick_pin)=64",
                Integer.class, first, second)).isEqualTo(2);
        assertThatThrownBy(() -> users.changeStatus(second, employee.id(), false)).isInstanceOf(IllegalArgumentException.class);
        db.update("insert into cliente(empresa_id,nombre,documento) values (?, 'Juan Perez','1234567'),(?, 'Juan Otro','1234567')", first, second);
        String bearer = token("first");
        for (String url : new String[]{"/api/usuarios", "/api/config/billing"}) {
            http.perform(get(url).header("Authorization", bearer)).andExpect(status().isForbidden());
        }
        db.update("update cliente set ruc='1.234.567-9' where empresa_id=? and documento='1234567'", first);
        for (String query : new String[]{"jUaN", "1234", "1234567-9"}) {
            http.perform(get("/api/clientes").param("q", query).header("Authorization", bearer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].nombre").value("Juan Perez"))
                    .andExpect(jsonPath("$[0].documento").value("1234567"));
        }
        http.perform(get("/api/clientes").header("Authorization", token("second")))
                .andExpect(jsonPath("$[0].nombre").value("Juan Otro"));
        assertThatThrownBy(() -> users.create(first, new UserAdminRequest("300", "Test", "Password42", null, "CAJERO", true)))
                .hasMessageContaining("plan");
        users.changeStatus(first, employee.id(), false);
        users.changeStatus(first, employee.id(), true);
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void failedPinBlockedAndAudited() {
        cashier(company("blocked"));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> auth.quickPin(new QuickPinRequest("blocked", "1111"), "local"))
                    .hasMessageContaining("PIN invalido");
        }
        assertThatThrownBy(() -> token("blocked")).hasMessageContaining("Demasiados");
        assertThat(db.queryForObject("select count(*) from seguridad_autenticacion_evento where event_type='ACCESS_BLOCKED' and lower(tenant_code)='blocked'", Integer.class)).isEqualTo(1);
    }

    @Test
    void companyProfileIsScopedAndPreservesBilling() throws Exception {
        long id = company("profile");
        long other = company("unrelated");
        cashier(id);
        String path = "/api/config/mi-empresa";
        String employee = token("profile");
        http.perform(get("/api/dashboard/setup").header("Authorization", employee)).andExpect(status().isForbidden());
        http.perform(multipart("/api/productos/importar-excel/confirmar").file(excel("001"))
                .header("Authorization", employee)).andExpect(status().isForbidden());
        http.perform(get(path).header("Authorization", employee)).andExpect(status().isForbidden());
        http.perform(put(path).header("Authorization", employee).contentType("application/json")
                .content("{\"name\":\"Blocked\"}")).andExpect(status().isForbidden());
        var login = auth.login(new LoginRequest("profile", "100", "Temporary42"), "local");
        String response = http.perform(post("/api/auth/change-temporary-password")
                .header("Authorization", "Bearer " + login.token()).contentType("application/json")
                .content("{\"newPassword\":\"ChangedProfile42\"}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String admin = "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("token").asText();
        http.perform(get("/api/admin/clientes").header("Authorization", admin)).andExpect(status().isForbidden());
        http.perform(get("/api/admin/clientes/pagos/estimaciones").header("Authorization", admin))
                .andExpect(status().isForbidden());
        http.perform(put(path).header("Authorization", admin).contentType("application/json").content("""
                {"companyId":%d,"code":"principal","name":" Libreria ","ruc":"123123-1","legalName":"Libros SA",
                 "email":"admin@example.com","address":"Centro","phone":"0981000000","planCode":"PREMIUM"}
                """.formatted(other))).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("profile"))
                .andExpect(jsonPath("$.name").value("Libreria"));
        http.perform(get(path).header("Authorization", admin)).andExpect(jsonPath("$.email").value("admin@example.com"));
        http.perform(get("/api/dashboard/setup").header("Authorization", admin))
                .andExpect(jsonPath("$.profile").value(true)).andExpect(jsonPath("$.password").value(true))
                .andExpect(jsonPath("$.employees").value(true)).andExpect(jsonPath("$.products").value(false))
                .andExpect(jsonPath("$.cash").value(false)).andExpect(jsonPath("$.sale").value(false));
        http.perform(multipart("/api/productos/importar-excel/confirmar").file(excel("001"))
                .header("Authorization", admin)).andExpect(jsonPath("$.importedCount").value(1));
        http.perform(get("/api/dashboard/setup").header("Authorization", admin))
                .andExpect(jsonPath("$.products").value(true));
        http.perform(get("/api/config/billing").header("Authorization", admin))
                .andExpect(jsonPath("$.commercialName").value("Libreria")).andExpect(jsonPath("$.ruc").value("123123-1"));
        assertThat(db.queryForObject("select nombre from empresa where id=?", String.class, other)).isEqualTo("unrelated");
        var summary = companies.findAll("SUPER_ADMIN", "principal").stream()
                .filter(c -> c.companyId() == id).findFirst().orElseThrow();
        assertThat(summary.ruc()).isEqualTo("123123-1");
        assertThat(summary.planCode()).isEqualTo("BASIC");
        db.update("insert into configuracion_facturacion(empresa_id,document_type,ruc) values(?, 'INTERNO','original')", id);
        http.perform(put(path).header("Authorization", admin).contentType("application/json")
                .content("{\"name\":\"Nueva\",\"ruc\":\"\"}")).andExpect(status().isOk());
        http.perform(get("/api/config/billing").header("Authorization", admin)).andExpect(jsonPath("$.ruc").value("original"));
        http.perform(put(path).header("Authorization", admin).contentType("application/json")
                .content("{\"name\":\"Nueva\",\"logoDataUrl\":\"invalid\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void temporaryPasswordAndReset() throws Exception {
        long id = company("change");
        var login = auth.login(new LoginRequest("change", "100", "Temporary42"), "local");
        String old = "Bearer " + login.token();
        http.perform(get("/api/usuarios").header("Authorization", old)).andExpect(status().isForbidden());
        String response = http.perform(post("/api/auth/change-temporary-password")
                        .header("Authorization", old).contentType("application/json")
                        .content("{\"newPassword\":\"Different42\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(false))
                .andReturn().getResponse().getContentAsString();
        String currentToken = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("token").asText();
        http.perform(get("/api/usuarios").header("Authorization", old)).andExpect(status().isUnauthorized());
        cashier(id);
        String bearer = "Bearer " + currentToken;
        http.perform(get("/api/usuarios").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[1].hasQuickPin").value(true))
                .andExpect(jsonPath("$[1].quickPin").doesNotExist());
        companies.resetAdminPassword("SUPER_ADMIN", "principal", id, new ClientAdminPasswordResetRequest("Another42"));
        http.perform(get("/api/usuarios").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void suspendedSubscriptionAndExpiredLicense() throws Exception {
        long id = company("expired");
        cashier(id);
        String bearer = token("expired");
        db.update("update suscripcion_empresa set status='SUSPENDED' where company_id=?", id);
        assertThatThrownBy(() -> token("expired")).isInstanceOf(IllegalStateException.class);
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isForbidden());
        db.update("update suscripcion_empresa set status='ACTIVE' where company_id=?", id);
        db.update("update empresa set licencia_vencimiento=current_date-1 where id=?", id);
        assertThatThrownBy(() -> token("expired")).hasMessageContaining("vencida");
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isForbidden());
    }
}

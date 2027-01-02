package com.guarani.pos.dashboard.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;

import static java.math.BigDecimal.ZERO;

public record CashProjection(BigDecimal banks, BigDecimal cash, BigDecimal opening,
                             BigDecimal pendingCredits, BigDecimal pendingDebits,
                             BigDecimal lateExpenses, List<Period> periods, List<Day> calendar,
                             LocalDate firstDeficit, BigDecimal minimum, LocalDate minimumDate) {
    public record Period(int days,LocalDate until,BigDecimal incoming,BigDecimal suppliers,
                         BigDecimal expenses,BigDecimal closing,BigDecimal withPos) {}
    public record Day(LocalDate date,BigDecimal incoming,BigDecimal suppliers,BigDecimal expenses,BigDecimal closing) {}
    private record Due(BigDecimal incoming,BigDecimal suppliers,BigDecimal expenses) {
        Due plus(Due other) {
            return new Due(incoming.add(other.incoming),suppliers.add(other.suppliers),expenses.add(other.expenses));
        }
    }

    static CashProjection load(JdbcTemplate db,ExpensePlans plans,long company,LocalDate today,
                               BigDecimal banks,BigDecimal cash) {
        var end=today.plusDays(90);
        var events=new TreeMap<LocalDate,Due>();
        db.query(FinanceService.BALANCES + """
                select due,sum(incoming),sum(outgoing) from balances
                where due between ? and ? group by due
                """,rs->{
                    events.put(rs.getObject(1,LocalDate.class),new Due(rs.getBigDecimal(2),rs.getBigDecimal(3),ZERO));
                },company,company,today,end);

        var late=ZERO;
        for(var month=today.withDayOfMonth(1);!month.isAfter(end);month=month.plusMonths(1)) {
            for(var item:plans.recurring(company,month)) {
                if(item.paid() || item.due().isAfter(end)) continue;
                if(item.due().isBefore(today)) late=late.add(item.amount());
                else events.merge(item.due(),new Due(ZERO,ZERO,item.amount()),Due::plus);
            }
        }

        // No bank date yet: show the net once in an alternative scenario only.
        var pending=db.queryForObject("""
                select coalesce(sum(bruto-comision) filter(where bruto>0),0),
                       coalesce(sum(comision-bruto) filter(where bruto<0),0)
                from pos_pendiente where empresa_id=?
                """,(rs,n)->new Due(rs.getBigDecimal(1),rs.getBigDecimal(2),ZERO),company);
        var opening=banks.add(cash);
        var balance=opening;
        var totals=new Due(ZERO,ZERO,ZERO);
        var minimum=opening;
        var minimumDate=today;
        LocalDate first=opening.signum()<0?today:null;
        var calendar=new ArrayList<Day>();
        var periods=new ArrayList<Period>();
        for(int i=0;i<=90;i++) {
            var date=today.plusDays(i);
            var due=events.get(date);
            if(due!=null) {
                totals=totals.plus(due);
                balance=balance.add(due.incoming()).subtract(due.suppliers()).subtract(due.expenses());
                calendar.add(new Day(date,due.incoming(),due.suppliers(),due.expenses(),balance));
                if(first==null && balance.signum()<0) first=date;
                if(balance.compareTo(minimum)<0) {
                    minimum=balance;
                    minimumDate=date;
                }
            }
            if(i==7 || i==15 || i==30 || i==90)
                periods.add(new Period(i,date,totals.incoming(),totals.suppliers(),totals.expenses(),
                        balance,balance.add(pending.incoming()).subtract(pending.suppliers())));
        }
        return new CashProjection(banks,cash,opening,pending.incoming(),pending.suppliers(),late,
                periods,calendar,first,minimum,minimumDate);
    }
}

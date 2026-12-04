package com.lanf.payment.service;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
public final class ProviderLegacyBudgetRestartProbe {
 public static void main(String[] args){String url=System.getenv("WI126_MYSQL_URL").replace("/wi126_synthetic?","/wi126_protocol?");if(!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{4,5}/wi126_protocol\\?.*") || url.startsWith("jdbc:mysql://127.0.0.1:3306/"))throw new IllegalStateException("owned SQL only");JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource(url,"root",""));if(!java.nio.file.Paths.get(System.getenv("WI126_MYSQL_DATADIR")).toAbsolutePath().normalize().equals(java.nio.file.Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize()))throw new IllegalStateException("owned datadir only");ProxyFactory p=new ProxyFactory(new PaymentRefundLedger(db));p.setProxyTargetClass(true);p.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(db.getDataSource()),new AnnotationTransactionAttributeSource()));PaymentRefundLedger ledger=(PaymentRefundLedger)p.getProxy();try{ledger.reserve(7,"ORD-1","B","RF-B",400,9L,2,"TX-1","MCH-7");throw new AssertionError("legacy held700 was lost across JVM restart");}catch(IllegalStateException expected){if(expected.getMessage()==null||!expected.getMessage().contains("可退额度"))throw expected;System.out.println("FRESH_JVM_UNVERIFIED_LEGACY_BUDGET_HELD_PASS");}}
}

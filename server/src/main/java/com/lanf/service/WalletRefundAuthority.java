package com.lanf.service;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.mapper.ShopMemberWalletMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.service.support.MemberAssetCoordinator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
/** Future-only, database-authoritative wallet debit lineage and refund conservation. */
@Service
public class WalletRefundAuthority {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MemberAssetCoordinator assetCoordinator;
    @Autowired private UserMapper userMapper;
    @Autowired private ShopMemberWalletMapper walletMapper;
    @Autowired private PaymentLedgerService paymentLedgerService;
    public static final class Allocation {
        public final int shopId;
        public final BigDecimal principal;
        public final BigDecimal gift;
        public final Long clearingId;
        public Allocation(int shopId, BigDecimal principal, BigDecimal gift, Long clearingId) {
            this.shopId=shopId;
            this.principal=principal;
            this.gift=gift;
            this.clearingId=clearingId;
        }
    }
    private static ApiException discrepancy(String detail) {
        return new ApiException(409,"WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW",
        "余额原支付来源或退款凭证不完整/冲突，须人工核实后处理: " + detail);
    }
    private static void require(boolean value,String detail) {
        if(!value) throw discrepancy(detail);
    }
    private static void one(int rows,String detail) {
        require(rows==1,detail);
    }
    private static int integer(Map<String,Object> row,String key) {
        return Math.toIntExact(((Number)row.get(key)).longValue());
    }
    private static long number(Map<String,Object> row,String key) {
        return ((Number)row.get(key)).longValue();
    }
    private static int fen(BigDecimal value) {
        return value.setScale(2,RoundingMode.UNNECESSARY).movePointRight(2).intValueExact();
    }
    private static BigDecimal money(int value) {
        return BigDecimal.valueOf(value,2);
    }
    private static int sum(int a,int b) {
        return Math.addExact(a,b);
    }
    private void requireTransaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Wallet authority requires enclosing settlement transaction");
    }
    private Map<String,Object> lockOrder(Order order) {
        require(order!=null && order.getId()!=null && order.getShop_id()!=null,"订单归属缺失");
        List<Map<String,Object>> rows=jdbcTemplate.queryForList("SELECT id,order_no,shop_id,wallet_debit_generation FROM t_order WHERE id=? FOR UPDATE",order.getId());
        require(rows.size()==1,"订单不存在");
        Map<String,Object> actual=rows.get(0);
        require(integer(actual,"shop_id")==order.getShop_id() && Objects.equals(actual.get("order_no"),order.getOrder_no()),"订单归属不匹配");
        return actual;
    }
    public void captureDebit(User payer,int shopId,String orderNo,BigDecimal principal,BigDecimal gift,List<Allocation> allocations) {
        requireTransaction();
        require(payer!=null && payer.getId()!=null && payer.getMerged_into_user_id()==null && payer.getOpenid()!=null,"原付款会员缺失");
        List<Map<String,Object>> os=jdbcTemplate.queryForList("SELECT id,transac_status,wallet_debit_generation FROM t_order WHERE order_no=? AND shop_id=? FOR UPDATE",orderNo,shopId);
        require(os.size()==1,"扣款订单归属缺失");
        Map<String,Object> order=os.get(0);
        require(!"success".equalsIgnoreCase(String.valueOf(order.get("transac_status"))),"当前订单已支付，禁止重复扣款");
        if(order.get("wallet_debit_generation")!=null) {
            String prior=String.valueOf(order.get("wallet_debit_generation"));
            Map<String,Object> old=jdbcTemplate.queryForMap("SELECT principal_fen,gift_fen FROM t_wallet_debit WHERE generation=?",prior);
            Map<String,Object> returned=jdbcTemplate.queryForMap("SELECT COALESCE(SUM(principal_fen),0) p,COALESCE(SUM(gift_fen),0) g FROM t_wallet_refund WHERE generation=?",prior);
            require(integer(old,"principal_fen")==integer(returned,"p") && integer(old,"gift_fen")==integer(returned,"g"),"上一支付代次尚未完整退回");
        }
        int p=fen(principal),g=fen(gift),ap=0,ag=0;
        Set<Integer> shops=new HashSet<>();
        require(p>=0 && g>=0 && sum(p,g)>0 && allocations!=null && !allocations.isEmpty(),"扣款分配为空或非法");
        for(Allocation a:allocations){
            require(a.shopId>0 && shops.add(a.shopId),"来源门店重复或非法");
            int sp=fen(a.principal),sg=fen(a.gift);
            require(sp>=0 && sg>=0 && sum(sp,sg)>0,"来源金额非法");
            ap=sum(ap,sp);
            ag=sum(ag,sg);
            verifyClearing(a.clearingId,orderNo,payer.getId(),a.shopId,shopId,sp,sg);
        }
        require(ap==p && ag==g,"来源合计不守恒");
        String generation=UUID.randomUUID().toString();
        one(jdbcTemplate.update("INSERT INTO t_wallet_debit(generation,order_id,order_no,shop_id,payer_user_id,payer_openid,principal_fen,gift_fen) VALUES(?,?,?,?,?,?,?,?)",generation,number(order,"id"),orderNo,shopId,payer.getId(),payer.getOpenid(),p,g),"原扣款凭证写入失败");
        for(Allocation a:allocations)one(jdbcTemplate.update("INSERT INTO t_wallet_debit_source(generation,source_shop_id,principal_fen,gift_fen,original_clearing_id) VALUES(?,?,?,?,?)",generation,a.shopId,fen(a.principal),fen(a.gift),a.clearingId),"来源分配写入失败");
        one(jdbcTemplate.update("UPDATE t_order SET wallet_debit_generation=? WHERE id=?",generation,number(order,"id")),"订单支付代次绑定失败");
    }
    private void verifyClearing(Long id,String orderNo,int userId,int sourceShop,int consumeShop,int p,int g){
        if(sourceShop==consumeShop){
            require(id==null,"同店分配不应有跨店清算");
            return;
        }
        require(id!=null,"跨店清算原凭证缺失");
        List<Map<String,Object>> rows=jdbcTemplate.queryForList("SELECT * FROM t_member_cross_shop_clearing WHERE id=?",id);
        require(rows.size()==1,"跨店清算原凭证不存在");
        Map<String,Object> c=rows.get(0);
        require(Objects.equals(orderNo,c.get("order_no")) && integer(c,"user_id")==userId && integer(c,"source_shop_id")==sourceShop && integer(c,"consume_shop_id")==consumeShop && fen((BigDecimal)c.get("principal_amount"))==p && fen((BigDecimal)c.get("gift_amount"))==g && fen((BigDecimal)c.get("total_amount"))==sum(p,g),"跨店清算原凭证冲突");
    }
    public void sealPayments(Order order,List<PaymentLedger> payments){
        requireTransaction();
        Map<String,Object> o=lockOrder(order);
        String generation=(String)o.get("wallet_debit_generation");
        require(generation!=null,"原扣款代次缺失");
        Map<String,Object>d=jdbcTemplate.queryForMap("SELECT * FROM t_wallet_debit WHERE generation=?",generation);
        int p=0,g=0;
        String request=null;
        Set<String>channels=new HashSet<>();
        for(PaymentLedger row:payments){
            String ch=row.getChannel();
            if(!PaymentLedger.CHANNEL_BALANCE_PRINCIPAL.equals(ch) && !PaymentLedger.CHANNEL_GIFT.equals(ch))continue;
            require(row.getId()!=null && channels.add(ch) && PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type()) && PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus()) && PaymentLedger.SOURCE_NATIVE.equals(row.getSource()) && PaymentLedger.TRUST_HIGH.equals(row.getTrust_level()) && Objects.equals(row.getOrder_no(),order.getOrder_no()) && Objects.equals(row.getOrder_id(),order.getId().longValue()) && Objects.equals(row.getShop_id(),order.getShop_id()) && row.getAmount_fen()!=null && row.getAmount_fen()>0,"原支付凭证不合法");
            if(request==null)request=row.getRequest_id();
            require(Objects.equals(request,row.getRequest_id()),"原支付请求不属于同一代次");
            if(PaymentLedger.CHANNEL_GIFT.equals(ch))g=row.getAmount_fen();
            else p=row.getAmount_fen();
            List<Long>existing=jdbcTemplate.queryForList("SELECT payment_ledger_id FROM t_wallet_debit_payment WHERE generation=? AND channel=?",Long.class,generation,ch);
            if(existing.isEmpty())one(jdbcTemplate.update("INSERT INTO t_wallet_debit_payment(generation,channel,payment_ledger_id) VALUES(?,?,?)",generation,ch,row.getId()),"原支付绑定失败");
            else require(existing.size()==1 && existing.get(0).equals(row.getId()),"原支付代次冲突");
        }
        require(p==integer(d,"principal_fen") && g==integer(d,"gift_fen"),"原支付和来源扣款不守恒");
        facts(order, o); // Verify persisted payment facts, not only the returned service objects.
    }
    private static final class Facts {
        Map<String,Object> debit;
        List<Map<String,Object>> sources;
        Map<String,Long> payments=new HashMap<>();
        int p,g;
    }
    private Facts facts(Order order,Map<String,Object> actual){
        String generation=(String)actual.get("wallet_debit_generation");
        require(generation!=null,"历史订单无可验证的来源分配");
        List<Map<String,Object>> ds=jdbcTemplate.queryForList("SELECT * FROM t_wallet_debit WHERE generation=?",generation);
        require(ds.size()==1,"原扣款凭证不存在");
        Facts f=new Facts();
        f.debit=ds.get(0);
        Map<String,Object>d=f.debit;
        require(number(d,"order_id")==order.getId().longValue() && integer(d,"shop_id")==order.getShop_id() && Objects.equals(d.get("order_no"),order.getOrder_no()),"原扣款订单归属冲突");
        f.sources=jdbcTemplate.queryForList("SELECT s.*,(SELECT COALESCE(SUM(r.principal_fen),0) FROM t_wallet_refund_source r WHERE r.debit_source_id=s.id) returned_p,(SELECT COALESCE(SUM(r.gift_fen),0) FROM t_wallet_refund_source r WHERE r.debit_source_id=s.id) returned_g FROM t_wallet_debit_source s WHERE s.generation=? ORDER BY s.id",generation);
        int sp=0,sg=0,rp=0,rg=0;
        for(Map<String,Object>s:f.sources){
            int p=integer(s,"principal_fen"),g=integer(s,"gift_fen"),pr=integer(s,"returned_p"),gr=integer(s,"returned_g");
            require(p>=pr && g>=gr && pr>=0 && gr>=0,"来源退款超额");
            sp=sum(sp,p);
            sg=sum(sg,g);
            rp=sum(rp,pr);
            rg=sum(rg,gr);
            verifyClearing(s.get("original_clearing_id")==null?null:number(s,"original_clearing_id"),order.getOrder_no(),integer(d,"payer_user_id"),integer(s,"source_shop_id"),order.getShop_id(),p,g);
        }
        require(sp==integer(d,"principal_fen") && sg==integer(d,"gift_fen"),"原扣款来源合计冲突");
        Map<String,Object> returned=jdbcTemplate.queryForMap("SELECT COALESCE(SUM(principal_fen),0) p,COALESCE(SUM(gift_fen),0) g FROM t_wallet_refund WHERE generation=?",generation);
        require(rp==integer(returned,"p") && rg==integer(returned,"g"),"退款来源和退款凭证不守恒");
        List<Map<String,Object>> ps=jdbcTemplate.queryForList("SELECT p.* FROM t_wallet_debit_payment b JOIN t_payment_ledger p ON p.id=b.payment_ledger_id WHERE b.generation=?",generation);
        int pp=0,pg=0;
        for(Map<String,Object>p:ps){
            String ch=(String)p.get("channel");
            int amount=integer(p,"amount_fen");
            require(PaymentLedger.ENTRY_TYPE_PAYMENT.equals(p.get("entry_type")) && PaymentLedger.STATUS_SUCCEEDED.equals(p.get("status")) && PaymentLedger.SOURCE_NATIVE.equals(p.get("source")) && PaymentLedger.TRUST_HIGH.equals(p.get("trust_level")) && number(p,"order_id")==order.getId().longValue() && integer(p,"shop_id")==order.getShop_id() && Objects.equals(p.get("order_no"),order.getOrder_no()) && amount>0 && !f.payments.containsKey(ch),"原支付凭证已冲突");
            f.payments.put(ch,number(p,"id"));
            int expectedReturned;
            if(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL.equals(ch)){
                pp=amount;
                expectedReturned=rp;
            }
            else {
                require(PaymentLedger.CHANNEL_GIFT.equals(ch),"原支付渠道不支持");
                pg=amount;
                expectedReturned=rg;
            }
            List<Map<String,Object>> refunds=jdbcTemplate.queryForList("SELECT * FROM t_payment_ledger WHERE original_ledger_id=? AND status='SUCCEEDED'",number(p,"id"));
            int ledgerReturned=0;
            for(Map<String,Object>r:refunds){
                require((PaymentLedger.ENTRY_TYPE_REFUND.equals(r.get("entry_type")) || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(r.get("entry_type"))) && integer(r,"amount_fen")<0 && ch.equals(r.get("channel")) && integer(r,"shop_id")==order.getShop_id() && number(r,"order_id")==order.getId().longValue() && Objects.equals(r.get("order_no"),order.getOrder_no()),"原支付退回流水冲突");
                // Every returned payment fact must have an exact immutable authority receipt, not a bare user credit.
                String component=PaymentLedger.CHANNEL_GIFT.equals(ch)?"gift_fen":"principal_fen";
                Integer count=jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_wallet_refund WHERE generation=? AND request_id=? AND "+component+"=?",Integer.class,generation,r.get("request_id"),-integer(r,"amount_fen"));
                require(count!=null && count==1,"存在无法核实的历史裸退款或冲正");
                ledgerReturned=sum(ledgerReturned,-integer(r,"amount_fen"));
            }
            require(ledgerReturned==expectedReturned,"支付退回流水与来源退款不一致");
        }
        List<Map<String,Object>> receipts = jdbcTemplate.queryForList("SELECT * FROM t_wallet_refund WHERE generation=? ORDER BY id", generation);
        for (Map<String,Object> receipt : receipts) {
            int receiptP = 0, receiptG = 0;
            List<Map<String,Object>> parts = jdbcTemplate.queryForList("SELECT r.*,s.generation,s.source_shop_id FROM t_wallet_refund_source r JOIN t_wallet_debit_source s ON s.id=r.debit_source_id WHERE r.refund_id=?", number(receipt,"id"));
            for (Map<String,Object> part : parts) {
                require(generation.equals(part.get("generation")), "退款来源跨支付代次");
                int p = integer(part,"principal_fen"), g = integer(part,"gift_fen");
                receiptP = sum(receiptP,p);
                receiptG = sum(receiptG,g);
                Long clearing = part.get("reversal_clearing_id") == null ? null : number(part,"reversal_clearing_id");
                verifyClearing(clearing, order.getOrder_no(), integer(receipt,"canonical_user_id"), integer(part,"source_shop_id"), order.getShop_id(), -p, -g);
            }
            require(receiptP == integer(receipt,"principal_fen") && receiptG == integer(receipt,"gift_fen"), "退款凭证与逐来源分账不一致");
        }
        Integer unbound = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_payment_ledger r WHERE r.shop_id=? AND r.order_no=? AND r.status='SUCCEEDED' AND r.entry_type IN ('REFUND','REVERSAL') AND r.channel IN ('BALANCE_PRINCIPAL','GIFT') AND (r.original_ledger_id IS NULL OR NOT EXISTS (SELECT 1 FROM t_wallet_debit_payment b JOIN t_wallet_debit d ON d.generation=b.generation WHERE b.payment_ledger_id=r.original_ledger_id AND d.shop_id=r.shop_id AND d.order_no=r.order_no))", Integer.class, order.getShop_id(), order.getOrder_no());
        require(unbound != null && unbound == 0, "存在无法归属原支付代次的历史余额退回流水");
        require(pp==sp && pg==sg,"原支付凭证缺失或金额不守恒");
        f.p=sp-rp;
        f.g=sg-rg;
        return f;
    }
    public boolean replay(Order order, String requestId, Integer requestedFen) {
        return assetCoordinator.executeInTransactionWithRetry(a -> {
            Map<String,Object> actual = lockOrder(order);
            List<Map<String,Object>> rows = jdbcTemplate.queryForList("SELECT * FROM t_wallet_refund WHERE shop_id=? AND order_no=? AND request_id=?", order.getShop_id(), order.getOrder_no(), requestId);
            if (rows.isEmpty()) return false;
            Facts f = facts(order, actual);
            Map<String,Object> r = rows.get(0);
            require(Objects.equals(f.debit.get("generation"), r.get("generation")) && (requestedFen == null || requestedFen == sum(integer(r,"principal_fen"), integer(r,"gift_fen"))), "退款请求与原支付代次或金额冲突");
            return true;
        }
        );
    }
    public BigDecimal balance(Order order) {
        return assetCoordinator.executeInTransactionWithRetry(a -> {
            Facts f = facts(order, lockOrder(order));
            return assetCoordinator.lockCanonicalUserForCredit(userMapper, integer(f.debit,"payer_user_id")).getBalance();
        }
        );
    }
    public String requestKey(Order order, String prefix, int sequence) {
        requireTransaction();
        Object generation = lockOrder(order).get("wallet_debit_generation");
        require(generation != null, "历史订单无可验证的来源分配");
        return prefix + generation + "_" + sequence;
    }
    private Map<Integer,ShopMemberWallet> lockVerifiedWallets(User canonical) {
        List<ShopMemberWallet> locked = walletMapper.selectWalletsByUserForUpdate(canonical.getId());
        Map<Integer,ShopMemberWallet> byShop = new TreeMap<>();
        int walletP = 0, walletG = 0;
        for (ShopMemberWallet w : locked) {
            require(w.getPrincipal_balance() != null && w.getGift_balance() != null && w.getPrincipal_balance().signum() >= 0 && w.getGift_balance().signum() >= 0 && w.getTotal_recharge_principal() != null && w.getTotal_recharge_gift() != null && w.getTotal_recharge_principal().signum() >= 0 && w.getTotal_recharge_gift().signum() >= 0, "当前门店钱包资产异常");
            require(byShop.put(w.getShop_id(), w) == null, "当前门店钱包来源重复");
            walletP = sum(walletP, fen(w.getPrincipal_balance()));
            walletG = sum(walletG, fen(w.getGift_balance()));
        }
        require(walletP == fen(canonical.getPrincipal_balance()) && walletG == fen(canonical.getGift_balance()), "当前会员与门店钱包分账不一致");
        return byShop;
    }
    public int[] remaining(Order order){
        return assetCoordinator.executeInTransactionWithRetry(a->{
            Map<String,Object>actual=lockOrder(order);
            Facts f=facts(order,actual);
            lockVerifiedWallets(assetCoordinator.lockCanonicalUserForCredit(userMapper,integer(f.debit,"payer_user_id")));
            return new int[]{
                f.p,f.g
            }
            ;
        }
        );
    }
    public boolean refund(Order order,int principalFen,int giftFen,String requestId,String businessDay){
        require(principalFen>=0 && giftFen>=0 && sum(principalFen,giftFen)>0,"退款金额非法");
        require(requestId!=null && !requestId.trim().isEmpty() && requestId.length()<=64,"退款请求标识缺失或过长");
        require(businessDay!=null && businessDay.matches("\\d{4}-\\d{2}-\\d{2}"),"退款营业日缺失");
        return assetCoordinator.executeInTransactionWithRetry(a->{
            Map<String,Object>actual=lockOrder(order);
            Facts f=facts(order,actual);
            String generation=(String)f.debit.get("generation");
            List<Map<String,Object>> replay=jdbcTemplate.queryForList("SELECT * FROM t_wallet_refund WHERE shop_id=? AND order_no=? AND request_id=?",order.getShop_id(),order.getOrder_no(),requestId);
            if(!replay.isEmpty()){
                Map<String,Object>r=replay.get(0);
                require(generation.equals(r.get("generation")) && integer(r,"principal_fen")==principalFen && integer(r,"gift_fen")==giftFen,"退款请求与原支付代次或金额冲突");
                return false;
            }
            require(principalFen<=f.p && giftFen<=f.g,"退款金额超过原支付剩余凭证");
            User canonical=assetCoordinator.lockCanonicalUserForCredit(userMapper,integer(f.debit,"payer_user_id"));
            Map<Integer,ShopMemberWallet> byShop = lockVerifiedWallets(canonical);
            long refundId=insertKey("INSERT INTO t_wallet_refund(generation,shop_id,order_no,request_id,canonical_user_id,principal_fen,gift_fen) VALUES(?,?,?,?,?,?,?)",generation,order.getShop_id(),order.getOrder_no(),requestId,canonical.getId(),principalFen,giftFen);
            int rp=principalFen,rg=giftFen;
            Date now=new Date();
            for(Map<String,Object>s:f.sources){
                int p=Math.min(rp,integer(s,"principal_fen")-integer(s,"returned_p")),g=Math.min(rg,integer(s,"gift_fen")-integer(s,"returned_g"));
                if(p+g==0)continue;
                rp-=p;
                rg-=g;
                int source=integer(s,"source_shop_id");
                ShopMemberWallet w=byShop.get(source);
                if(w==null){
                    w=ShopMemberWallet.builder().user_id(canonical.getId()).shop_id(source).principal_balance(money(p)).gift_balance(money(g)).total_recharge_principal(money(0)).total_recharge_gift(money(0)).created_at(now).updated_at(now).build();
                    one(walletMapper.insert(w),"退款来源门店钱包创建失败");
                    byShop.put(source,w);
                }
                else one(walletMapper.addWalletAssets(w.getId(),money(p),money(g),money(0),money(0),now),"退款来源门店钱包入账失败");
                Long clearing=null;
                if(source!=order.getShop_id())clearing=insertKey("INSERT INTO t_member_cross_shop_clearing(order_no,user_id,source_shop_id,consume_shop_id,principal_amount,gift_amount,total_amount,clearing_status) VALUES(?,?,?,?,?,?,?,'PENDING')",order.getOrder_no(),canonical.getId(),source,order.getShop_id(),money(-p),money(-g),money(-p-g));
                one(jdbcTemplate.update("INSERT INTO t_wallet_refund_source(refund_id,debit_source_id,principal_fen,gift_fen,reversal_clearing_id) VALUES(?,?,?,?,?)",refundId,number(s,"id"),p,g,clearing),"退款来源凭证写入失败");
            }
            require(rp==0 && rg==0,"退款来源分配不足");
            one(userMapper.addBalanceAndGift(canonical.getId(),money(principalFen),money(giftFen)),"退款会员资产入账失败");
            recordRefund(order,PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,principalFen,requestId,businessDay,f.payments);
            recordRefund(order,PaymentLedger.CHANNEL_GIFT,giftFen,requestId,businessDay,f.payments);
            return true;
        }
        );
    }
    private void recordRefund(Order order,String channel,int amount,String key,String day,Map<String,Long>payments){
        if(amount==0)return;
        PaymentLedger row=paymentLedgerService.recordRefund(order,channel,amount,null,key,day,payments.get(channel),null);
        require(row!=null && row.getId()!=null && row.getAmount_fen()!=null && row.getAmount_fen()==-amount && PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus()) && PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type()) && Objects.equals(row.getOriginal_ledger_id(),payments.get(channel)) && Objects.equals(row.getRequest_id(),key) && Objects.equals(row.getOrder_no(),order.getOrder_no()) && Objects.equals(row.getShop_id(),order.getShop_id()) && channel.equals(row.getChannel()),"退款支付流水持久化失败");
    }
    private long insertKey(String sql,Object...args){
        KeyHolder keys=new GeneratedKeyHolder();
        int rows=jdbcTemplate.update(con->{
            PreparedStatement ps=con.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<args.length;i++)ps.setObject(i+1,args[i]);
            return ps;
        }
        ,keys);
        one(rows,"退款权威凭证写入失败");
        require(keys.getKey()!=null,"退款权威凭证主键缺失");
        return keys.getKey().longValue();
    }
}

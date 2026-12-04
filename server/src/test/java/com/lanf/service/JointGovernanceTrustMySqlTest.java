package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** New representative combined contracts on the never-imported baseline; no component proof replay. */
public class JointGovernanceTrustMySqlTest {
    @Test
    void normalizedActivePhoneAliasesRefuseAmbiguousIdentity() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                User a = f.user("phone-owner-a", "0.00", "0.00");
                User b = f.user("phone-owner-b", "0.00", "0.00");
                // Actual baseline phone VARCHAR(11): a local 8-digit historical number and its stored hyphen alias fit.
                String phone = "2" + f.phone().substring(4);
                f.fixturePhone(a, phone);
                User unique = f.users.getUserByPhone(phone);
                if (unique == null || !a.getId().equals(unique.getId()))
                    throw new IllegalStateException("unique-phone positive control cannot resolve its original user");
                f.fixturePhone(b, phone.substring(0, 4) + "-" + phone.substring(4));
                ApiException observed = null;
                try { f.users.getUserByPhone(phone); }
                catch (ApiException rejection) { observed = rejection; }
                final ApiException rejected = observed;
                User afterA = f.userMapper.selectById(a.getId());
                User afterB = f.userMapper.selectById(b.getId());
                assertAll("JOINT_PHONE_AMBIGUITY",
                        () -> assertNotNull(rejected, "two active normalized phone aliases require explicit review"),
                        () -> assertEquals(409, rejected == null ? 0 : rejected.getHttpStatus()),
                        () -> assertEquals("PHONE_REVIEW_REQUIRED", rejected == null ? null : rejected.getErrorCode()),
                        () -> assertNull(afterA.getMerged_into_user_id(), "lookup never invents asset ownership"),
                        () -> assertNull(afterB.getMerged_into_user_id(), "lookup never invents asset ownership"));
            });
        }
    }

    @Test
    void mergedInviteeOnlyRewardPreservesPrivateEventAndDerivedCounter() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                User primary = f.user("coupon-canonical", "0.00", "0.00");
                User original = f.user("joint-original", "5.00", "1.00");
                User inviter = f.user("coupon-inviter", "0.00", "0.00");
                f.wallet(primary.getId(), 1, "0.00", "0.00");
                f.wallet(original.getId(), 2, "5.00", "1.00");
                Coupon template = f.inviteeOnlyTemplate();
                if (template.getId() == null || !Integer.valueOf(1).equals(template.getStatus())
                        || !Integer.valueOf(3).equals(template.getStock())
                        || !Integer.valueOf(0).equals(template.getGranted_count())
                        || template.getStart_time() == null || template.getStart_time().after(new Date())
                        || template.getEnd_time() == null || !template.getEnd_time().after(new Date()))
                    throw new IllegalStateException("invitee template status/date/stock/count prerequisites are invalid");
                int inviteeTemplates = f.coupons.selectCount(new QueryWrapper<Coupon>().eq("coupon_name", "新用户注册券").eq("status", 1));
                int inviterTemplates = f.coupons.selectCount(new QueryWrapper<Coupon>().eq("coupon_name", "邀请好友奖励券").eq("status", 1));
                if (inviteeTemplates != 1 || inviterTemplates != 0)
                    throw new IllegalStateException("invitee-only scenario requires exactly its real active template");
                InviteRecord event = new InviteRecord();
                event.setInviter_openid(inviter.getOpenid());
                event.setInvitee_openid(original.getOpenid());
                event.setInvite_code("R4" + f.token.substring(0, 8));
                event.setStatus(0);
                event.setCreate_time(new Date());
                if (f.inviteRecords.insert(event) != 1) throw new IllegalStateException("invite event fixture failed");
                InviteRecord before = f.inviteRecords.selectById(event.getId());
                Coupon stale = f.coupons.selectById(template.getId());

                f.merges.mergeUsers(primary.getId(), original.getId(), "wi124", "R4 private event and trusted asset credit");
                User mergedOwner = f.userMapper.selectById(primary.getId());
                User mergedOriginal = f.userMapper.selectById(original.getId());
                if (!primary.getId().equals(mergedOriginal.getMerged_into_user_id())
                        || new BigDecimal("6.00").compareTo(mergedOwner.getBalance()) != 0)
                    throw new IllegalStateException("real verified asset-merge prerequisite failed");
                InviteRecord afterMerge = f.inviteRecords.selectById(event.getId());
                f.invites.giveReward(event.getInvite_code(), original.getOpenid());
                f.invites.giveReward(event.getInvite_code(), original.getOpenid());
                Coupon afterGrant = f.coupons.selectById(template.getId());
                List<UserCoupon> issued = f.userCoupons.selectList(new QueryWrapper<UserCoupon>().eq("coupon_id", template.getId()));
                InviteRecord after = f.inviteRecords.selectById(event.getId());
                Coupon patch;
                try {
                    patch = new ObjectMapper().readValue("{\"id\":" + template.getId()
                            + ",\"description\":\"R4 metadata\",\"granted_count\":" + stale.getGranted_count() + "}", Coupon.class);
                } catch (java.io.IOException invalidFixtureJson) { throw new IllegalStateException(invalidFixtureJson); }
                R metadata = f.adminCoupons.update(patch);
                Coupon afterMetadata = f.coupons.selectById(template.getId());
                long canonicalAssets = issued.stream().filter(c -> primary.getOpenid().equals(c.getUser_openid())).count();
                long originalAssets = issued.stream().filter(c -> original.getOpenid().equals(c.getUser_openid())).count();

                assertAll("JOINT_INVITE_ASSET_COUNTER",
                        () -> assertEquals(before.getInvitee_openid(), afterMerge.getInvitee_openid(), "asset merge preserves original invitation identity"),
                        () -> assertEquals(1, issued.size(), "repeated invitee-only event issues exactly one coupon"),
                        () -> assertEquals(1L, canonicalAssets, "trusted invite credit follows verified canonical asset owner"),
                        () -> assertEquals(0L, originalAssets, "merged identity retains private event, not a second asset wallet"),
                        () -> assertEquals(Integer.valueOf(2), afterGrant.getStock(), "one real grant consumes one stock"),
                        () -> assertEquals(Integer.valueOf(1), afterGrant.getGranted_count(), "derived grant count reflects the single committed-intent asset"),
                        () -> assertEquals(0, metadata.get("code"), "real admin metadata update succeeds"),
                        () -> assertEquals("R4 metadata", afterMetadata.getDescription()),
                        () -> assertEquals(Integer.valueOf(1), afterMetadata.getGranted_count(), "stale client metric cannot overwrite derived count"),
                        () -> assertEquals(before.getInviter_openid(), after.getInviter_openid()),
                        () -> assertEquals(before.getInvitee_openid(), after.getInvitee_openid()),
                        () -> assertEquals(before.getStatus(), after.getStatus(), "invitee-only grant never fabricates inviter completion"),
                        () -> assertEquals(before.getReward_type(), after.getReward_type()),
                        () -> assertEquals(before.getReward_id(), after.getReward_id()),
                        () -> assertEquals(before.getReward_time(), after.getReward_time()));
            });
        }
    }

    @Test
    void unscopedVoidFailureCannotOverrideObservedRefundMoney() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                User original = f.user("joint-original", "50.00", "10.00");
                f.wallet(original.getId(), 2, "50.00", "10.00");
                Order order = f.order("R4-VOID", original.getOpenid());
                Map<String, Object> pay = new LinkedHashMap<>();
                pay.put("order_no", order.getOrder_no()); pay.put("payment_method", "balance");
                pay.put("openid", original.getOpenid()); pay.put("request_id", "R4-PAY-" + order.getId());
                R payment = f.cashier.checkout(1, pay);
                if (!Integer.valueOf(0).equals(payment.get("code"))) throw new IllegalStateException("real checkout fixture failed: " + payment);
                Map<String, Object> refund = new LinkedHashMap<>();
                refund.put("refund_amount", 20.0); refund.put("request_id", "R4-REF-" + order.getId());
                R restored = f.cashier.refundWalletComponent(order.getOrder_no(), refund, 1);
                if (!Integer.valueOf(0).equals(restored.get("code"))) throw new IllegalStateException("real refund fixture failed: " + restored);
                long actualRefundMoney = f.ledgers.listByOrder(1, order.getOrder_no()).stream()
                        .filter(x -> PaymentLedger.ENTRY_TYPE_REFUND.equals(x.getEntry_type()))
                        .mapToLong(PaymentLedger::getAmount_fen).sum();
                OrderVoid record = OrderVoid.builder().void_no("R4-V-" + f.token).order_id(order.getId())
                        .order_no(order.getOrder_no()).shop_id(1).status(OrderVoid.STATUS_PROCESSING)
                        .reason("R4 no exact terminal authority").order_version(0)
                        .original_amount_fen(2000L).refund_amount_fen(2000L).build();
                if (f.voidRecords.insert(record) != 1) throw new IllegalStateException("void fixture insert failed");
                OrderVoidStep step = OrderVoidStep.builder().void_id(record.getId()).void_no(record.getVoid_no())
                        .step_no(1).step_type(OrderVoidStep.STEP_WECHAT_REFUND).status(OrderVoidStep.STATUS_PROCESSING)
                        .idempotency_key("R4-S-" + f.token).target_channel("wechat").amount_fen(2000L).retry_count(0).build();
                if (f.voidSteps.insert(step) != 1) throw new IllegalStateException("void step fixture insert failed");
                int exactRequests = f.jdbc.queryForObject("SELECT COUNT(*) FROM t_payment_refund_request WHERE order_no=?", Integer.class, order.getOrder_no());
                f.billVoids.onPaymentRefundFailed(order.getOrder_no(), "wechat", "unverified failure text");
                OrderVoid after = f.voidRecords.selectById(record.getId());
                OrderVoidStep afterStep = f.voidSteps.selectById(step.getId());
                assertAll("JOINT_TERMINAL_TRUST",
                        () -> assertEquals(-2000L, actualRefundMoney, "real refund money remains a signed financial fact"),
                        () -> assertEquals(0, exactRequests, "there is no exact provider request or verified terminal fact"),
                        () -> assertEquals(OrderVoidStep.STATUS_PROCESSING, afterStep.getStatus(), "unscoped text cannot fail a current void step"),
                        () -> assertEquals(OrderVoid.STATUS_PROCESSING, after.getStatus(), "unscoped failure cannot force manual-intervention state"));
            });
        }
    }
}

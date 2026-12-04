package com.lanf.payment.service;
/** Explicit financial-hook test boundary; not provider transport/provenance certification. */
public final class ProviderVoidHookProofs {
 public static PaymentRefundLedger.Entry successful(String order,int shop,String key,String out,int fen,Long originalId){return new PaymentRefundLedger.Entry(order,key,out,fen,fen,"SUCCESS",shop,9L,2,"TX_TEST","MCH_TEST",originalId,fen,"PROVIDER_TEST");}
}

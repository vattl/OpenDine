package com.lanf.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Exact nonnegative yuan at the existing decimal(10,2) business boundary. */
public final class ExactMoney {
    private static final long MAX_FEN = 9999999999L;
    private ExactMoney() { }
    public static long fen(Double value) {
        if (value == null || !Double.isFinite(value)) throw new IllegalArgumentException("金额缺失或非有限数");
        return fen(BigDecimal.valueOf(value));
    }
    public static long optionalFen(Double value) { return value == null ? 0L : fen(value); }
    public static long fen(BigDecimal value) {
        if (value == null || value.signum() < 0) throw new IllegalArgumentException("金额缺失或为负数");
        try {
            long result=value.movePointRight(2).setScale(0,RoundingMode.UNNECESSARY).longValueExact();
            if(result>MAX_FEN) throw new IllegalArgumentException("金额超出允许范围");
            return result;
        } catch(ArithmeticException e) { throw new IllegalArgumentException("金额精度或范围非法",e); }
    }
    public static long add(long left,long right) { long n=Math.addExact(left,right); if(n<0||n>MAX_FEN) throw new IllegalArgumentException("金额超出允许范围"); return n; }
    public static BigDecimal yuan(long fen) { return BigDecimal.valueOf(fen,2); }
}

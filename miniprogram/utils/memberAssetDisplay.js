function valueOrMask(value, integer) {
  if (typeof value !== "number" && !(typeof value === "string" && /^\d+(\.\d+)?$/.test(value))) return "—";
  const number = Number(value);
  if (!Number.isFinite(number) || number < 0 || (integer && !Number.isSafeInteger(number))) return "—";
  return number;
}

export function assetDisplayForProfile(profile, legacyCouponCount) {
  const masked = { balance: "—", points: "—", couponCount: "—" };
  if (!profile || (profile.memberAccessRequired !== undefined && profile.memberAccessRequired !== false)) return masked;
  const scoped = "memberSummary" in profile || "memberAccessRequired" in profile;
  const source = scoped ? profile.memberSummary : profile;
  if (!source || typeof source !== "object") return masked;
  return {
    balance: valueOrMask(source.balance, false),
    points: valueOrMask(source.points, true),
    couponCount: valueOrMask(scoped ? source.couponCount : legacyCouponCount ?? source.couponCount, true)
  };
}

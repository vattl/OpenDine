class ShopSummary {
  const ShopSummary({
    required this.id,
    required this.code,
    required this.name,
    this.settleTime = '04:00',
  });

  final int id;
  final String code;
  final String name;
  final String settleTime;

  ShopSummary copyWith({
    int? id,
    String? code,
    String? name,
    String? settleTime,
  }) {
    return ShopSummary(
      id: id ?? this.id,
      code: code ?? this.code,
      name: name ?? this.name,
      settleTime: settleTime ?? this.settleTime,
    );
  }
}

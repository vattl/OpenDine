import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../../../core/app_state.dart';
import '../data/auth_repository.dart';
import '../data/cashier_account_storage.dart';

/// OpenDine Cloud 管理端 SaaS 登录页（WI-151：分屏式品牌与多门店云端认证工作台）。
class LoginPage extends StatefulWidget {
  const LoginPage({
    super.key,
    required this.appState,
    required this.repository,
    this.accountStorage,
    this.themeMode = ThemeMode.light,
    this.onToggleTheme,
  });

  final AppState appState;
  final AuthRepository repository;
  final CashierAccountStorage? accountStorage;
  final ThemeMode themeMode;
  final VoidCallback? onToggleTheme;

  @override
  State<LoginPage> createState() => _LoginPageState();
}

enum _AuthPaneMode { login, trialRegister, enterpriseApply }

class _LoginPageState extends State<LoginPage> {
  final TextEditingController usernameController = TextEditingController();
  final TextEditingController passwordController = TextEditingController();

  // 模式 C：14 天免费试用自助开店（手机号为主登录账号）
  final TextEditingController trialShopController = TextEditingController();
  final TextEditingController trialPassController = TextEditingController();
  final TextEditingController trialContactController = TextEditingController();
  final TextEditingController trialPhoneController = TextEditingController();

  // 模式 C：企业/连锁入驻申请留资
  final TextEditingController applyBrandController = TextEditingController();
  final TextEditingController applyContactController = TextEditingController();
  final TextEditingController applyPhoneController = TextEditingController();
  final TextEditingController applyBusinessController =
      TextEditingController(text: '正餐/烧烤');
  final TextEditingController applyRemarkController = TextEditingController();
  String _applyStoreRange = '2-5家';

  // 人机算术防刷验证码
  final TextEditingController captchaAnswerController = TextEditingController();
  String _captchaId = '';
  String _captchaQuestion = '';
  bool _captchaLoading = false;

  _AuthPaneMode _mode = _AuthPaneMode.login;
  bool loading = false;
  bool obscurePassword = true;
  bool rememberAccount = true;
  List<String> savedAccounts = const [];
  bool showAccountDropdown = false;
  late final CashierAccountStorage _accountStorage;
  String? error;
  String? _applicationReceiptNo;
  String? _applicationReceiptMsg;

  @override
  void initState() {
    super.initState();
    _accountStorage = widget.accountStorage ?? CashierAccountStorage();
    _loadSavedAccounts();
  }

  Future<void> _loadSavedAccounts() async {
    final accounts = await _accountStorage.getSavedAccounts();
    final remember = await _accountStorage.getRememberMe();
    if (!mounted) return;
    setState(() {
      savedAccounts = accounts;
      rememberAccount = remember;
      if (remember && accounts.isNotEmpty && usernameController.text.isEmpty) {
        usernameController.text = accounts.first;
      }
    });
  }

  Future<void> _removeSavedAccount(String account) async {
    await _accountStorage.removeAccount(account);
    final updated = await _accountStorage.getSavedAccounts();
    if (!mounted) return;
    setState(() {
      savedAccounts = updated;
      if (usernameController.text.trim() == account) {
        usernameController.text = updated.isNotEmpty ? updated.first : '';
      }
      if (updated.isEmpty) {
        showAccountDropdown = false;
      }
    });
  }

  @override
  void dispose() {
    usernameController.dispose();
    passwordController.dispose();
    trialShopController.dispose();
    trialPassController.dispose();
    trialContactController.dispose();
    trialPhoneController.dispose();
    applyBrandController.dispose();
    applyContactController.dispose();
    applyPhoneController.dispose();
    applyBusinessController.dispose();
    applyRemarkController.dispose();
    captchaAnswerController.dispose();
    super.dispose();
  }

  void _switchMode(_AuthPaneMode next) {
    if (_mode == next || loading) return;
    setState(() {
      _mode = next;
      error = null;
      _applicationReceiptNo = null;
      _applicationReceiptMsg = null;
      captchaAnswerController.clear();
    });
    if (next != _AuthPaneMode.login && _captchaQuestion.isEmpty) {
      _refreshCaptcha();
    }
  }

  Future<void> _refreshCaptcha() async {
    setState(() {
      _captchaLoading = true;
      captchaAnswerController.clear();
    });
    try {
      final res = await widget.repository.fetchOnboardingCaptcha();
      if (!mounted) return;
      setState(() {
        _captchaId = res.captchaId;
        _captchaQuestion = res.question;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _captchaId = '';
        _captchaQuestion = '点击重试获取';
      });
    } finally {
      if (mounted) setState(() => _captchaLoading = false);
    }
  }

  Future<void> _submitTrialRegister() async {
    final phone = trialPhoneController.text.replaceAll(RegExp(r'[\s\-]'), '');
    final password = trialPassController.text;
    final shopName = trialShopController.text.trim();
    final contactName = trialContactController.text.trim();
    final answer = captchaAnswerController.text.trim();

    if (!RegExp(r'^1[3-9]\d{9}$').hasMatch(phone)) {
      setState(() => error = '请输入有效的 11 位中国大陆手机号（将作为您的登录账号）');
      return;
    }
    if (password.length < 6 || password.length > 72) {
      setState(() => error = '请设置 6~72 位登录密码');
      return;
    }
    if (shopName.isEmpty) {
      setState(() => error = '请填写品牌或门店名称');
      return;
    }
    if (answer.isEmpty || _captchaId.isEmpty) {
      setState(() => error = '请输入人机算术验证码结果');
      return;
    }

    setState(() {
      loading = true;
      error = null;
    });
    try {
      final session = await widget.repository.registerTrialAccount(
        username: phone,
        password: password,
        shopName: shopName,
        realName: contactName.isNotEmpty ? contactName : shopName,
        contactPhone: phone,
        captchaId: _captchaId,
        captchaAnswer: answer,
      );
      await _accountStorage.saveAccount(phone, remember: rememberAccount);
      if (!mounted) return;
      widget.appState.applySession(session);
    } on ApiException catch (e) {
      if (mounted) {
        setState(() => error = e.message);
        _refreshCaptcha();
      }
    } catch (_) {
      if (mounted) {
        setState(() => error = '试用开通失败，请检查网络或刷新验证码后重试');
        _refreshCaptcha();
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _submitEnterpriseApply() async {
    final brandName = applyBrandController.text.trim();
    final contactName = applyContactController.text.trim();
    final phone = applyPhoneController.text.trim();
    final answer = captchaAnswerController.text.trim();

    if (brandName.isEmpty || contactName.isEmpty || phone.isEmpty) {
      setState(() => error = '请完整填写品牌名称、联系人与联系电话');
      return;
    }
    if (answer.isEmpty || _captchaId.isEmpty) {
      setState(() => error = '请输入人机算术验证码结果');
      return;
    }

    setState(() {
      loading = true;
      error = null;
    });
    try {
      final res = await widget.repository.submitOnboardingApplication(
        brandName: brandName,
        contactName: contactName,
        contactPhone: phone,
        storeCountRange: _applyStoreRange,
        businessType: applyBusinessController.text.trim(),
        remark: applyRemarkController.text.trim(),
        captchaId: _captchaId,
        captchaAnswer: answer,
      );
      if (!mounted) return;
      setState(() {
        _applicationReceiptNo = res.applicationNo;
        _applicationReceiptMsg = res.message;
        applyBrandController.clear();
        applyContactController.clear();
        applyPhoneController.clear();
        applyRemarkController.clear();
        captchaAnswerController.clear();
      });
    } on ApiException catch (e) {
      if (mounted) {
        setState(() => error = e.message);
        _refreshCaptcha();
      }
    } catch (_) {
      if (mounted) {
        setState(() => error = '入驻申请提交失败，请检查网络或刷新验证码后重试');
        _refreshCaptcha();
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  String _formatCloudHost(String rawUrl) {
    final trimmed = rawUrl.trim();
    if (trimmed.isEmpty) return 'cloud.opendine';
    final uri = Uri.tryParse(trimmed);
    if (uri != null && uri.host.isNotEmpty) {
      final hasCustomPort =
          uri.hasPort && uri.port != 80 && uri.port != 443;
      return hasCustomPort ? '${uri.host}:${uri.port}' : uri.host;
    }
    return trimmed;
  }

  Future<void> _login() async {
    final username = usernameController.text.trim();
    final password = passwordController.text;
    if (username.isEmpty || password.isEmpty) {
      setState(() => error = '请输入员工工号 / 管理员账号和登录密码');
      return;
    }

    setState(() {
      loading = true;
      error = null;
      showAccountDropdown = false;
    });
    try {
      final session = await widget.repository.login(
        username: username,
        password: password,
      );
      final accountToSave =
          session.workNo.isNotEmpty ? session.workNo : username;
      await _accountStorage.saveAccount(
        accountToSave,
        remember: rememberAccount,
      );
      if (!mounted) return;
      widget.appState.applySession(session);
    } on ApiException catch (e) {
      if (mounted) setState(() => error = e.message);
    } catch (_) {
      if (mounted) setState(() => error = '登录失败，请检查账号、密码或网络连接');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final cloudHost = _formatCloudHost(widget.appState.baseUrl);

    return Scaffold(
      backgroundColor: isDark ? const Color(0xFF0F172A) : Colors.white,
      body: LayoutBuilder(
        builder: (context, constraints) {
          final isWide = constraints.maxWidth >= 960;
          if (!isWide) {
            return _buildCompactLayout(
              context: context,
              isDark: isDark,
              cloudHost: cloudHost,
            );
          }
          return Row(
            children: [
              const Expanded(
                flex: 56,
                child: _SaasBrandShowcasePane(),
              ),
              Expanded(
                flex: 44,
                child: _buildAuthPane(
                  context: context,
                  isDark: isDark,
                  cloudHost: cloudHost,
                  showLeftDivider: true,
                ),
              ),
            ],
          );
        },
      ),
    );
  }

  Widget _buildCompactLayout({
    required BuildContext context,
    required bool isDark,
    required String cloudHost,
  }) {
    return Column(
      children: [
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          decoration: const BoxDecoration(
            gradient: LinearGradient(
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
              colors: [Color(0xFF0B1221), Color(0xFF132042)],
            ),
          ),
          child: Row(
            children: [
              const _BrandLogoMark(size: 34),
              const SizedBox(width: 12),
              const Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'OpenDine管理后台',
                    style: TextStyle(
                      color: Colors.white,
                      fontSize: 16,
                      fontWeight: FontWeight.w700,
                      letterSpacing: -0.2,
                    ),
                  ),
                  Text(
                    '餐饮连锁云端经营平台',
                    style: TextStyle(
                      color: Color(0xFF94A3B8),
                      fontSize: 11.5,
                    ),
                  ),
                ],
              ),
              const Spacer(),
              _CloudNodePill(cloudHost: cloudHost, darkSurface: true),
              if (widget.onToggleTheme != null) ...[
                const SizedBox(width: 8),
                _ThemeToggleButton(
                  isDark: isDark,
                  darkSurface: true,
                  onTap: widget.onToggleTheme!,
                ),
              ],
            ],
          ),
        ),
        Expanded(
          child: _buildAuthPane(
            context: context,
            isDark: isDark,
            cloudHost: cloudHost,
            showTopBar: false,
            showLeftDivider: false,
          ),
        ),
      ],
    );
  }

  Widget _buildAuthPane({
    required BuildContext context,
    required bool isDark,
    required String cloudHost,
    bool showTopBar = true,
    bool showLeftDivider = false,
  }) {
    final bgColor = isDark ? const Color(0xFF0F172A) : Colors.white;
    final inkPrimary =
        isDark ? const Color(0xFFF8FAFC) : const Color(0xFF0F172A);
    final inkSecondary =
        isDark ? const Color(0xFF94A3B8) : const Color(0xFF64748B);
    final labelColor =
        isDark ? const Color(0xFFE2E8F0) : const Color(0xFF334155);
    final borderColor =
        isDark ? const Color(0xFF1E293B) : const Color(0xFFE2E8F0);
    final inputFill = isDark ? const Color(0xFF131D33) : Colors.white;
    final noteBg =
        isDark ? const Color(0xFF1E293B) : const Color(0xFFF8FAFC);

    return Container(
      decoration: BoxDecoration(
        color: bgColor,
        border: showLeftDivider
            ? Border(left: BorderSide(color: borderColor))
            : null,
      ),
      child: Column(
        children: [
          if (showTopBar)
            Padding(
              padding: const EdgeInsets.fromLTRB(32, 24, 32, 0),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  _CloudNodePill(cloudHost: cloudHost, darkSurface: isDark),
                  if (widget.onToggleTheme != null) ...[
                    const SizedBox(width: 10),
                    _ThemeToggleButton(
                      isDark: isDark,
                      darkSurface: isDark,
                      onTap: widget.onToggleTheme!,
                    ),
                  ],
                ],
              ),
            ),
          Expanded(
            child: Center(
              child: SingleChildScrollView(
                padding: const EdgeInsets.symmetric(
                  horizontal: 36,
                  vertical: 24,
                ),
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 420),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      _buildModeSwitcher(
                        isDark: isDark,
                        borderColor: borderColor,
                        inkPrimary: inkPrimary,
                        inkSecondary: inkSecondary,
                      ),
                      const SizedBox(height: 22),
                      if (_mode == _AuthPaneMode.login) ...[
                        Text(
                          '欢迎登录管理控制台',
                          style: TextStyle(
                            fontSize: 28,
                            fontWeight: FontWeight.w700,
                            letterSpacing: -0.5,
                            color: inkPrimary,
                          ),
                        ),
                        const SizedBox(height: 8),
                        Text(
                          '请输入注册手机号或员工工号，系统将自动校验租户归属并拉取授权门店与功能权限。',
                          style: TextStyle(
                            fontSize: 13.5,
                            height: 1.6,
                            color: inkSecondary,
                          ),
                        ),
                        const SizedBox(height: 24),
                        Text(
                          '手机号 / 员工工号',
                          style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w600,
                            color: labelColor,
                          ),
                        ),
                        const SizedBox(height: 8),
                        TextField(
                          controller: usernameController,
                          enabled: !loading,
                          textInputAction: TextInputAction.next,
                          style: TextStyle(fontSize: 14.5, color: inkPrimary),
                          decoration: _inputDecoration(
                            hintText: '请输入 11 位手机号（老账号/工号仍可登录）',
                            prefixIcon: Icons.phone_android_rounded,
                            fillColor: inputFill,
                            borderColor: borderColor,
                            hintColor: inkSecondary,
                            isDark: isDark,
                            suffixIcon: savedAccounts.isNotEmpty
                                ? IconButton(
                                    tooltip: '已记住的历史账户',
                                    onPressed: loading
                                        ? null
                                        : () => setState(
                                              () => showAccountDropdown =
                                                  !showAccountDropdown,
                                            ),
                                    icon: Icon(
                                      showAccountDropdown
                                          ? Icons.keyboard_arrow_up_rounded
                                          : Icons.keyboard_arrow_down_rounded,
                                      size: 20,
                                      color: inkSecondary,
                                    ),
                                  )
                                : null,
                          ),
                        ),
                        if (showAccountDropdown && savedAccounts.isNotEmpty) ...[
                          const SizedBox(height: 6),
                          Container(
                            decoration: BoxDecoration(
                              color: isDark
                                  ? const Color(0xFF1E293B)
                                  : Colors.white,
                              borderRadius: BorderRadius.circular(10),
                              border: Border.all(color: borderColor),
                              boxShadow: [
                                BoxShadow(
                                  color: Colors.black.withValues(
                                    alpha: isDark ? 0.3 : 0.08,
                                  ),
                                  blurRadius: 12,
                                  offset: const Offset(0, 4),
                                ),
                              ],
                            ),
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                for (final acc in savedAccounts)
                                  InkWell(
                                    onTap: () {
                                      setState(() {
                                        usernameController.text = acc;
                                        showAccountDropdown = false;
                                      });
                                    },
                                    borderRadius: BorderRadius.circular(8),
                                    child: Padding(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 12,
                                        vertical: 8,
                                      ),
                                      child: Row(
                                        children: [
                                          Icon(
                                            Icons.history_rounded,
                                            size: 16,
                                            color: inkSecondary,
                                          ),
                                          const SizedBox(width: 8),
                                          Expanded(
                                            child: Text(
                                              acc,
                                              style: TextStyle(
                                                fontSize: 13.5,
                                                color: inkPrimary,
                                              ),
                                              overflow: TextOverflow.ellipsis,
                                            ),
                                          ),
                                          IconButton(
                                            tooltip: '移除该历史账户',
                                            padding: EdgeInsets.zero,
                                            constraints: const BoxConstraints(
                                              minWidth: 28,
                                              minHeight: 28,
                                            ),
                                            onPressed: () =>
                                                _removeSavedAccount(acc),
                                            icon: Icon(
                                              Icons.close_rounded,
                                              size: 16,
                                              color: inkSecondary,
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ),
                              ],
                            ),
                          ),
                        ],
                        const SizedBox(height: 16),
                        Text(
                          '登录密码',
                          style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w600,
                            color: labelColor,
                          ),
                        ),
                        const SizedBox(height: 8),
                        TextField(
                          controller: passwordController,
                          enabled: !loading,
                          obscureText: obscurePassword,
                          textInputAction: TextInputAction.done,
                          onSubmitted: (_) => loading ? null : _login(),
                          style: TextStyle(fontSize: 14.5, color: inkPrimary),
                          decoration: _inputDecoration(
                            hintText: '请输入登录密码',
                            prefixIcon: Icons.lock_outline_rounded,
                            fillColor: inputFill,
                            borderColor: borderColor,
                            hintColor: inkSecondary,
                            isDark: isDark,
                            suffixIcon: IconButton(
                              tooltip: obscurePassword ? '显示密码' : '隐藏密码',
                              onPressed: loading
                                  ? null
                                  : () => setState(
                                        () =>
                                            obscurePassword = !obscurePassword,
                                      ),
                              icon: Icon(
                                obscurePassword
                                    ? Icons.visibility_outlined
                                    : Icons.visibility_off_outlined,
                                size: 18,
                                color: inkSecondary,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(height: 12),
                        Row(
                          children: [
                            InkWell(
                              onTap: loading
                                  ? null
                                  : () => setState(
                                        () =>
                                            rememberAccount = !rememberAccount,
                                      ),
                              borderRadius: BorderRadius.circular(6),
                              child: Padding(
                                padding: const EdgeInsets.symmetric(
                                  vertical: 4,
                                  horizontal: 2,
                                ),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    SizedBox(
                                      width: 20,
                                      height: 20,
                                      child: Checkbox(
                                        key: const Key(
                                          'login-remember-account-checkbox',
                                        ),
                                        value: rememberAccount,
                                        onChanged: loading
                                            ? null
                                            : (v) => setState(
                                                  () => rememberAccount =
                                                      v ?? true,
                                                ),
                                        materialTapTargetSize:
                                            MaterialTapTargetSize.shrinkWrap,
                                        visualDensity: VisualDensity.compact,
                                      ),
                                    ),
                                    const SizedBox(width: 8),
                                    Text(
                                      '记住账户',
                                      style: TextStyle(
                                        fontSize: 13,
                                        color: labelColor,
                                        fontWeight: FontWeight.w500,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                            const Spacer(),
                            if (savedAccounts.isNotEmpty)
                              Text(
                                '已记住 ${savedAccounts.length} 个账户',
                                style: TextStyle(
                                  fontSize: 12,
                                  color: inkSecondary,
                                ),
                              ),
                          ],
                        ),
                        const SizedBox(height: 16),
                        if (error != null) ...[
                          _buildErrorBox(error!, isDark),
                          const SizedBox(height: 16),
                        ],
                        _buildPrimaryCta(
                          isDark: isDark,
                          label: '登录控制台',
                          loadingLabel: '正在校验权限...',
                          onPressed: _login,
                        ),
                        const SizedBox(height: 18),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 14,
                            vertical: 12,
                          ),
                          decoration: BoxDecoration(
                            color: noteBg,
                            borderRadius: BorderRadius.circular(10),
                            border: Border.all(color: borderColor),
                          ),
                          child: Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Padding(
                                padding: const EdgeInsets.only(top: 1),
                                child: Icon(
                                  Icons.verified_user_outlined,
                                  size: 16,
                                  color: inkSecondary,
                                ),
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Text(
                                  '企业级多门店数据隔离保护。新商户可点击上方「免费试用」1 分钟开通 14 天隔离试用，连锁品牌可切换「企业入驻」申请专属顾问开通。',
                                  style: TextStyle(
                                    fontSize: 12,
                                    height: 1.55,
                                    color: inkSecondary,
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ] else if (_mode == _AuthPaneMode.trialRegister) ...[
                        _buildTrialRegisterForm(
                          isDark: isDark,
                          inkPrimary: inkPrimary,
                          inkSecondary: inkSecondary,
                          labelColor: labelColor,
                          borderColor: borderColor,
                          inputFill: inputFill,
                        ),
                      ] else ...[
                        _buildEnterpriseApplyForm(
                          isDark: isDark,
                          inkPrimary: inkPrimary,
                          inkSecondary: inkSecondary,
                          labelColor: labelColor,
                          borderColor: borderColor,
                          inputFill: inputFill,
                          noteBg: noteBg,
                        ),
                      ],
                    ],
                  ),
                ),
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.only(bottom: 20),
            child: Text(
              'OpenDine管理后台',
              style: TextStyle(
                fontSize: 12,
                color: inkSecondary.withValues(alpha: 0.85),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildModeSwitcher({
    required bool isDark,
    required Color borderColor,
    required Color inkPrimary,
    required Color inkSecondary,
  }) {
    final trackBg = isDark ? const Color(0xFF1E293B) : const Color(0xFFF1F5F9);
    final activeBg = isDark ? const Color(0xFF0F172A) : Colors.white;
    final items = const [
      (_AuthPaneMode.login, '账号登录'),
      (_AuthPaneMode.trialRegister, '免费试用'),
      (_AuthPaneMode.enterpriseApply, '企业入驻'),
    ];
    return Container(
      padding: const EdgeInsets.all(4),
      decoration: BoxDecoration(
        color: trackBg,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: borderColor),
      ),
      child: Row(
        children: [
          for (final item in items)
            Expanded(
              child: GestureDetector(
                onTap: () => _switchMode(item.$1),
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 160),
                  padding: const EdgeInsets.symmetric(vertical: 8),
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: _mode == item.$1 ? activeBg : Colors.transparent,
                    borderRadius: BorderRadius.circular(7),
                    boxShadow: _mode == item.$1 && !isDark
                        ? [
                            BoxShadow(
                              color: Colors.black.withValues(alpha: 0.05),
                              blurRadius: 4,
                              offset: const Offset(0, 1),
                            ),
                          ]
                        : null,
                  ),
                  child: Text(
                    item.$2,
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight:
                          _mode == item.$1 ? FontWeight.w600 : FontWeight.w500,
                      color: _mode == item.$1 ? inkPrimary : inkSecondary,
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildErrorBox(String message, bool isDark) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: isDark ? const Color(0xFF450A0A) : const Color(0xFFFEF2F2),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: isDark ? const Color(0xFF991B1B) : const Color(0xFFFECACA),
        ),
      ),
      child: Row(
        children: [
          Icon(
            Icons.error_outline_rounded,
            size: 17,
            color: isDark ? const Color(0xFFFCA5A5) : const Color(0xFFDC2626),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              message,
              style: TextStyle(
                fontSize: 12.5,
                height: 1.45,
                color:
                    isDark ? const Color(0xFFFECACA) : const Color(0xFFB91C1C),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPrimaryCta({
    required bool isDark,
    required String label,
    required String loadingLabel,
    required VoidCallback onPressed,
  }) {
    return SizedBox(
      height: 46,
      child: FilledButton(
        onPressed: loading ? null : onPressed,
        style: FilledButton.styleFrom(
          backgroundColor:
              isDark ? const Color(0xFF3B82F6) : const Color(0xFF0F172A),
          foregroundColor: Colors.white,
          disabledBackgroundColor:
              isDark ? const Color(0xFF1E3A8A) : const Color(0xFF475569),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(10),
          ),
          elevation: 0,
        ),
        child: loading
            ? Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: Colors.white,
                    ),
                  ),
                  const SizedBox(width: 10),
                  Text(
                    loadingLabel,
                    style: const TextStyle(
                      fontSize: 14.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ],
              )
            : Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Text(
                    label,
                    style: const TextStyle(
                      fontSize: 14.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(width: 8),
                  const Icon(Icons.arrow_forward_rounded, size: 17),
                ],
              ),
      ),
    );
  }

  Widget _buildCaptchaRow({
    required bool isDark,
    required Color inkPrimary,
    required Color inkSecondary,
    required Color borderColor,
    required Color inputFill,
  }) {
    return Row(
      children: [
        Expanded(
          child: TextField(
            controller: captchaAnswerController,
            enabled: !loading,
            keyboardType: TextInputType.number,
            style: TextStyle(fontSize: 14, color: inkPrimary),
            decoration: _inputDecoration(
              hintText: '输入右侧算式结果',
              prefixIcon: Icons.shield_outlined,
              fillColor: inputFill,
              borderColor: borderColor,
              hintColor: inkSecondary,
              isDark: isDark,
            ),
          ),
        ),
        const SizedBox(width: 10),
        InkWell(
          onTap: _captchaLoading ? null : _refreshCaptcha,
          borderRadius: BorderRadius.circular(10),
          child: Container(
            height: 48,
            padding: const EdgeInsets.symmetric(horizontal: 14),
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: isDark ? const Color(0xFF1E293B) : const Color(0xFFF1F5F9),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: borderColor),
            ),
            child: _captchaLoading
                ? const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        _captchaQuestion.isEmpty ? '点击获取' : _captchaQuestion,
                        style: TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w700,
                          color: inkPrimary,
                        ),
                      ),
                      const SizedBox(width: 6),
                      Icon(Icons.refresh_rounded, size: 15, color: inkSecondary),
                    ],
                  ),
          ),
        ),
      ],
    );
  }

  Widget _buildTrialRegisterForm({
    required bool isDark,
    required Color inkPrimary,
    required Color inkSecondary,
    required Color labelColor,
    required Color borderColor,
    required Color inputFill,
  }) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(
          '开通 14 天免费试用',
          style: TextStyle(
            fontSize: 24,
            fontWeight: FontWeight.w700,
            letterSpacing: -0.4,
            color: inkPrimary,
          ),
        ),
        const SizedBox(height: 6),
        Text(
          '使用手机号一键注册，自动初始化独立 14 天试用租户与首个门店，开通后直接进入管理控制台。',
          style: TextStyle(fontSize: 13, height: 1.55, color: inkSecondary),
        ),
        const SizedBox(height: 18),
        TextField(
          controller: trialPhoneController,
          enabled: !loading,
          keyboardType: TextInputType.phone,
          style: TextStyle(fontSize: 14, color: inkPrimary),
          decoration: _inputDecoration(
            hintText: '11 位手机号 *（作为 SaaS 登录账号）',
            prefixIcon: Icons.phone_android_rounded,
            fillColor: inputFill,
            borderColor: borderColor,
            hintColor: inkSecondary,
            isDark: isDark,
          ),
        ),
        const SizedBox(height: 12),
        TextField(
          controller: trialPassController,
          enabled: !loading,
          obscureText: obscurePassword,
          style: TextStyle(fontSize: 14, color: inkPrimary),
          decoration: _inputDecoration(
            hintText: '设置登录密码 *（6~72 位）',
            prefixIcon: Icons.lock_outline_rounded,
            fillColor: inputFill,
            borderColor: borderColor,
            hintColor: inkSecondary,
            isDark: isDark,
            suffixIcon: IconButton(
              tooltip: obscurePassword ? '显示密码' : '隐藏密码',
              onPressed: loading
                  ? null
                  : () => setState(() => obscurePassword = !obscurePassword),
              icon: Icon(
                obscurePassword
                    ? Icons.visibility_outlined
                    : Icons.visibility_off_outlined,
                size: 18,
                color: inkSecondary,
              ),
            ),
          ),
        ),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              flex: 3,
              child: TextField(
                controller: trialShopController,
                enabled: !loading,
                style: TextStyle(fontSize: 14, color: inkPrimary),
                decoration: _inputDecoration(
                  hintText: '品牌或门店名称 *',
                  prefixIcon: Icons.storefront_outlined,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              flex: 2,
              child: TextField(
                controller: trialContactController,
                enabled: !loading,
                style: TextStyle(fontSize: 14, color: inkPrimary),
                decoration: _inputDecoration(
                  hintText: '联系人姓名',
                  prefixIcon: Icons.badge_outlined,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 12),
        _buildCaptchaRow(
          isDark: isDark,
          inkPrimary: inkPrimary,
          inkSecondary: inkSecondary,
          borderColor: borderColor,
          inputFill: inputFill,
        ),
        const SizedBox(height: 16),
        if (error != null) ...[
          _buildErrorBox(error!, isDark),
          const SizedBox(height: 12),
        ],
        _buildPrimaryCta(
          isDark: isDark,
          label: '立即开通 14 天试用',
          loadingLabel: '正在初始化租户与门店...',
          onPressed: _submitTrialRegister,
        ),
      ],
    );
  }

  Widget _buildEnterpriseApplyForm({
    required bool isDark,
    required Color inkPrimary,
    required Color inkSecondary,
    required Color labelColor,
    required Color borderColor,
    required Color inputFill,
    required Color noteBg,
  }) {
    if (_applicationReceiptNo != null) {
      return Container(
        padding: const EdgeInsets.all(20),
        decoration: BoxDecoration(
          color: isDark ? const Color(0xFF064E3B).withValues(alpha: 0.35) : const Color(0xFFECFDF5),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(
            color: isDark ? const Color(0xFF059669) : const Color(0xFFA7F3D0),
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.check_circle_rounded, color: Color(0xFF10B981), size: 22),
                const SizedBox(width: 8),
                Text(
                  '企业入驻申请已提交',
                  style: TextStyle(
                    fontSize: 17,
                    fontWeight: FontWeight.w700,
                    color: inkPrimary,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            Text(
              '申请单号：$_applicationReceiptNo',
              style: TextStyle(
                fontSize: 13.5,
                fontWeight: FontWeight.w600,
                color: isDark ? const Color(0xFF6EE7B7) : const Color(0xFF047857),
              ),
            ),
            const SizedBox(height: 6),
            Text(
              _applicationReceiptMsg ?? '平台顾问将在 1 个工作日内审核并为您开通正式租户。',
              style: TextStyle(fontSize: 13, height: 1.55, color: inkSecondary),
            ),
            const SizedBox(height: 16),
            OutlinedButton(
              onPressed: () => _switchMode(_AuthPaneMode.login),
              child: const Text('返回账号登录'),
            ),
          ],
        ),
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(
          '申请企业正式入驻',
          style: TextStyle(
            fontSize: 24,
            fontWeight: FontWeight.w700,
            letterSpacing: -0.4,
            color: inkPrimary,
          ),
        ),
        const SizedBox(height: 6),
        Text(
          '适合多门店直营/连锁品牌，提交后由平台超管审核开通正式套餐与专属账号。',
          style: TextStyle(fontSize: 13, height: 1.55, color: inkSecondary),
        ),
        const SizedBox(height: 16),
        TextField(
          controller: applyBrandController,
          enabled: !loading,
          style: TextStyle(fontSize: 14, color: inkPrimary),
          decoration: _inputDecoration(
            hintText: '品牌/公司名称 *',
            prefixIcon: Icons.business_outlined,
            fillColor: inputFill,
            borderColor: borderColor,
            hintColor: inkSecondary,
            isDark: isDark,
          ),
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: TextField(
                controller: applyContactController,
                enabled: !loading,
                style: TextStyle(fontSize: 14, color: inkPrimary),
                decoration: _inputDecoration(
                  hintText: '联系人姓名 *',
                  prefixIcon: Icons.person_outline_rounded,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: TextField(
                controller: applyPhoneController,
                enabled: !loading,
                keyboardType: TextInputType.phone,
                style: TextStyle(fontSize: 14, color: inkPrimary),
                decoration: _inputDecoration(
                  hintText: '联系电话 *',
                  prefixIcon: Icons.phone_outlined,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: DropdownButtonFormField<String>(
                initialValue: _applyStoreRange,
                isExpanded: true,
                decoration: _inputDecoration(
                  hintText: '门店规模',
                  prefixIcon: Icons.layers_outlined,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
                items: const [
                  DropdownMenuItem(value: '单店', child: Text('单店')),
                  DropdownMenuItem(value: '2-5家', child: Text('2-5家')),
                  DropdownMenuItem(value: '6-20家', child: Text('6-20家')),
                  DropdownMenuItem(value: '20家以上', child: Text('20家以上')),
                ],
                onChanged: loading
                    ? null
                    : (v) {
                        if (v != null) setState(() => _applyStoreRange = v);
                      },
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: TextField(
                controller: applyBusinessController,
                enabled: !loading,
                style: TextStyle(fontSize: 14, color: inkPrimary),
                decoration: _inputDecoration(
                  hintText: '餐饮业态',
                  prefixIcon: Icons.restaurant_outlined,
                  fillColor: inputFill,
                  borderColor: borderColor,
                  hintColor: inkSecondary,
                  isDark: isDark,
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        TextField(
          controller: applyRemarkController,
          enabled: !loading,
          maxLines: 2,
          style: TextStyle(fontSize: 13.5, color: inkPrimary),
          decoration: _inputDecoration(
            hintText: '需求说明（可选：如 KDS 后厨、小程序点餐、多店切日对账）',
            prefixIcon: Icons.notes_rounded,
            fillColor: inputFill,
            borderColor: borderColor,
            hintColor: inkSecondary,
            isDark: isDark,
          ),
        ),
        const SizedBox(height: 10),
        _buildCaptchaRow(
          isDark: isDark,
          inkPrimary: inkPrimary,
          inkSecondary: inkSecondary,
          borderColor: borderColor,
          inputFill: inputFill,
        ),
        const SizedBox(height: 14),
        if (error != null) ...[
          _buildErrorBox(error!, isDark),
          const SizedBox(height: 12),
        ],
        _buildPrimaryCta(
          isDark: isDark,
          label: '提交企业入驻申请',
          loadingLabel: '正在提交申请...',
          onPressed: _submitEnterpriseApply,
        ),
      ],
    );
  }

  InputDecoration _inputDecoration({
    required String hintText,
    required IconData prefixIcon,
    required Color fillColor,
    required Color borderColor,
    required Color hintColor,
    required bool isDark,
    Widget? suffixIcon,
  }) {
    final focusColor =
        isDark ? const Color(0xFF60A5FA) : const Color(0xFF2563EB);
    return InputDecoration(
      hintText: hintText,
      hintStyle: TextStyle(color: hintColor.withValues(alpha: 0.7), fontSize: 14),
      filled: true,
      fillColor: fillColor,
      prefixIcon: Icon(prefixIcon, size: 18, color: hintColor),
      suffixIcon: suffixIcon,
      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: borderColor),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: borderColor),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: focusColor, width: 1.5),
      ),
    );
  }
}

class _SaasBrandShowcasePane extends StatelessWidget {
  const _SaasBrandShowcasePane();

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: const BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [
            Color(0xFF0A1120),
            Color(0xFF0E172C),
            Color(0xFF141E40),
          ],
        ),
      ),
      child: Stack(
        children: [
          const Positioned.fill(
            child: CustomPaint(painter: _SaasGridPainter()),
          ),
          Positioned(
            top: -120,
            left: -80,
            child: IgnorePointer(
              child: Container(
                width: 420,
                height: 420,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  gradient: RadialGradient(
                    colors: [
                      const Color(0xFF3B82F6).withValues(alpha: 0.22),
                      Colors.transparent,
                    ],
                  ),
                ),
              ),
            ),
          ),
          Positioned(
            bottom: -140,
            right: -60,
            child: IgnorePointer(
              child: Container(
                width: 460,
                height: 460,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  gradient: RadialGradient(
                    colors: [
                      const Color(0xFF6366F1).withValues(alpha: 0.22),
                      Colors.transparent,
                    ],
                  ),
                ),
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 48, vertical: 36),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const _BrandLogoMark(size: 40),
                    const SizedBox(width: 14),
                    const Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'OpenDine管理后台',
                          style: TextStyle(
                            color: Colors.white,
                            fontSize: 18,
                            fontWeight: FontWeight.w700,
                            letterSpacing: -0.3,
                          ),
                        ),
                        SizedBox(height: 1),
                        Text(
                          '餐饮连锁云端经营平台',
                          style: TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                    const Spacer(),
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 6,
                      ),
                      decoration: BoxDecoration(
                        color: const Color(0xFF3B82F6).withValues(alpha: 0.14),
                        borderRadius: BorderRadius.circular(999),
                        border: Border.all(
                          color: const Color(0xFF60A5FA).withValues(alpha: 0.30),
                        ),
                      ),
                      child: const Text(
                        'Enterprise SaaS · v2.1',
                        style: TextStyle(
                          color: Color(0xFF93C5FD),
                          fontSize: 12,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                    ),
                  ],
                ),
                const Spacer(),
                ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 540),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Container(
                            width: 7,
                            height: 7,
                            decoration: BoxDecoration(
                              color: const Color(0xFF10B981),
                              shape: BoxShape.circle,
                              boxShadow: [
                                BoxShadow(
                                  color: const Color(0xFF10B981)
                                      .withValues(alpha: 0.55),
                                  blurRadius: 8,
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(width: 8),
                          const Text(
                            'MULTI-STORE CLOUD OPERATIONS',
                            style: TextStyle(
                              color: Color(0xFF60A5FA),
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              letterSpacing: 1.0,
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 14),
                      const Text(
                        '多门店智慧餐饮\n云端经营与增长中枢',
                        style: TextStyle(
                          color: Colors.white,
                          fontSize: 36,
                          fontWeight: FontWeight.w800,
                          height: 1.22,
                          letterSpacing: -0.6,
                        ),
                      ),
                      const SizedBox(height: 14),
                      const Text(
                        '面向直营与连锁餐饮的一体化 SaaS 管理控制台。统一掌控多门店营业报表、财务切日对账、会员资产与小程序营销，实时协同 POS 收银与 KDS 后厨。',
                        style: TextStyle(
                          color: Color(0xFF94A3B8),
                          fontSize: 14.5,
                          height: 1.65,
                        ),
                      ),
                      const SizedBox(height: 28),
                      const _CapabilityCard(
                        icon: Icons.domain_rounded,
                        iconColor: Color(0xFF60A5FA),
                        title: '多租户与门店权限隔离',
                        subtitle:
                            '总部 / 区域 / 门店三级授权体系，登录后自动加载管辖门店与 RBAC 细粒度权限。',
                      ),
                      const SizedBox(height: 12),
                      const _CapabilityCard(
                        icon: Icons.schedule_rounded,
                        iconColor: Color(0xFF34D399),
                        title: '自定义营业切日与实时财务对账',
                        subtitle:
                            '支持跨午夜门店按 settle_time 精准切日，收银、管理端与日结快照口径 1:1 对齐。',
                      ),
                      const SizedBox(height: 12),
                      const _CapabilityCard(
                        icon: Icons.campaign_rounded,
                        iconColor: Color(0xFFA78BFA),
                        title: '会员资产运营与小程序视觉管控',
                        subtitle:
                            '储值钱包幂等调账、合规条件领券中心、首页轮播与横向 Banner 实时同步上线。',
                      ),
                    ],
                  ),
                ),
                const Spacer(),
                const Wrap(
                  spacing: 18,
                  runSpacing: 8,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          Icons.lock_outline_rounded,
                          size: 14,
                          color: Color(0xFFF59E0B),
                        ),
                        SizedBox(width: 6),
                        Text(
                          'HTTPS / TLS 加密传输',
                          style: TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          Icons.bolt_rounded,
                          size: 15,
                          color: Color(0xFFFB923C),
                        ),
                        SizedBox(width: 4),
                        Text(
                          'POS · KDS · 小程序云端协同',
                          style: TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                    Text(
                      '© 2026 OpenDine SaaS',
                      style: TextStyle(
                        color: Color(0xFF64748B),
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _CapabilityCard extends StatelessWidget {
  const _CapabilityCard({
    required this.icon,
    required this.iconColor,
    required this.title,
    required this.subtitle,
  });

  final IconData icon;
  final Color iconColor;
  final String title;
  final String subtitle;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.035),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(
          color: Colors.white.withValues(alpha: 0.08),
        ),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 36,
            height: 36,
            decoration: BoxDecoration(
              color: iconColor.withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Icon(icon, size: 19, color: iconColor),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 14,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 3),
                Text(
                  subtitle,
                  style: const TextStyle(
                    color: Color(0xFF94A3B8),
                    fontSize: 12.5,
                    height: 1.5,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _BrandLogoMark extends StatelessWidget {
  const _BrandLogoMark({required this.size});

  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      alignment: Alignment.center,
      decoration: BoxDecoration(
        gradient: const LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [Color(0xFF3B82F6), Color(0xFF6366F1)],
        ),
        borderRadius: BorderRadius.circular(size * 0.28),
        boxShadow: [
          BoxShadow(
            color: const Color(0xFF3B82F6).withValues(alpha: 0.35),
            blurRadius: 16,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: Text(
        'OD',
        style: TextStyle(
          color: Colors.white,
          fontSize: size * 0.40,
          fontWeight: FontWeight.w800,
          letterSpacing: -0.4,
        ),
      ),
    );
  }
}

class _CloudNodePill extends StatelessWidget {
  const _CloudNodePill({
    required this.cloudHost,
    required this.darkSurface,
  });

  final String cloudHost;
  final bool darkSurface;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
      decoration: BoxDecoration(
        color: darkSurface
            ? Colors.white.withValues(alpha: 0.06)
            : const Color(0xFFF1F5F9),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(
          color: darkSurface
              ? Colors.white.withValues(alpha: 0.12)
              : const Color(0xFFE2E8F0),
        ),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 7,
            height: 7,
            decoration: const BoxDecoration(
              color: Color(0xFF10B981),
              shape: BoxShape.circle,
            ),
          ),
          const SizedBox(width: 7),
          Text(
            '云端节点：$cloudHost',
            style: TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w500,
              color: darkSurface
                  ? const Color(0xFFCBD5E1)
                  : const Color(0xFF475569),
            ),
          ),
        ],
      ),
    );
  }
}

class _ThemeToggleButton extends StatelessWidget {
  const _ThemeToggleButton({
    required this.isDark,
    required this.darkSurface,
    required this.onTap,
  });

  final bool isDark;
  final bool darkSurface;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: isDark ? '切换至浅色主题' : '切换至深色主题',
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: Container(
          width: 34,
          height: 34,
          decoration: BoxDecoration(
            color: darkSurface
                ? Colors.white.withValues(alpha: 0.06)
                : const Color(0xFFF1F5F9),
            borderRadius: BorderRadius.circular(10),
            border: Border.all(
              color: darkSurface
                  ? Colors.white.withValues(alpha: 0.12)
                  : const Color(0xFFE2E8F0),
            ),
          ),
          child: Icon(
            isDark ? Icons.light_mode_outlined : Icons.dark_mode_outlined,
            size: 17,
            color: darkSurface
                ? const Color(0xFFFBBF24)
                : const Color(0xFF475569),
          ),
        ),
      ),
    );
  }
}

class _SaasGridPainter extends CustomPainter {
  const _SaasGridPainter();

  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..color = Colors.white.withValues(alpha: 0.035)
      ..strokeWidth = 1;
    const step = 44.0;
    for (double x = 0; x <= size.width; x += step) {
      canvas.drawLine(Offset(x, 0), Offset(x, size.height), paint);
    }
    for (double y = 0; y <= size.height; y += step) {
      canvas.drawLine(Offset(0, y), Offset(size.width, y), paint);
    }
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}

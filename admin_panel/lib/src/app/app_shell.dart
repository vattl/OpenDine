import 'package:flutter/material.dart';

import '../core/app_state.dart';

typedef ShellPageBuilder = Widget Function(BuildContext context);

class ShellPage {
  const ShellPage({
    required this.title,
    required this.icon,
    required this.requiredPermission,
    required this.builder,
    this.permissionOr,
    this.tenantScoped = false,
  });

  final String title;
  final IconData icon;
  final String requiredPermission;
  final String? permissionOr;
  final bool tenantScoped;
  final ShellPageBuilder builder;
}

class ShellPageGroup {
  const ShellPageGroup({
    required this.title,
    required this.icon,
    required this.pages,
  });

  final String title;
  final IconData icon;
  final List<ShellPage> pages;
}

class AppShell extends StatefulWidget {
  const AppShell({super.key, required this.appState, required this.groups});

  final AppState appState;
  final List<ShellPageGroup> groups;

  @override
  State<AppShell> createState() => _AppShellState();
}

class _AppShellState extends State<AppShell> {
  final _scaffoldKey = GlobalKey<ScaffoldState>();
  bool collapsed = false;

  bool _allowed(ShellPage page) {
    return widget.appState.hasPermission(page.requiredPermission) ||
        (page.permissionOr != null &&
            widget.appState.hasPermission(page.permissionOr!));
  }

  @override
  Widget build(BuildContext context) {
    final groups = [
      for (final group in widget.groups)
        ShellPageGroup(
          title: group.title,
          icon: group.icon,
          pages: group.pages.where(_allowed).toList(growable: false),
        ),
    ].where((group) => group.pages.isNotEmpty).toList(growable: false);
    final pages = [for (final group in groups) ...group.pages];
    if (pages.isEmpty) {
      return const Scaffold(body: Center(child: Text('当前账号没有可访问的后台页面')));
    }

    final selectedIndex = widget.appState.selectedIndex
        .clamp(0, pages.length - 1)
        .toInt();
    final selected = pages[selectedIndex];

    ShellPageGroup selectedGroup = groups.first;
    for (final group in groups) {
      if (group.pages.contains(selected)) {
        selectedGroup = group;
        break;
      }
    }

    final compact =
        selected.tenantScoped && MediaQuery.sizeOf(context).width < 760;
    Widget sidebar({required bool inDrawer}) => _Sidebar(
      groups: groups,
      selectedGroup: selectedGroup,
      selected: selected,
      collapsed: !inDrawer && collapsed,
      onSelected: (page) {
        if (inDrawer) Navigator.of(context).pop();
        widget.appState.selectPage(pages.indexOf(page));
      },
      onToggle: inDrawer
          ? () => Navigator.of(context).pop()
          : () => setState(() => collapsed = !collapsed),
      onLogout: () {
        if (inDrawer) Navigator.of(context).pop();
        widget.appState.logout();
      },
    );
    return Scaffold(
      key: _scaffoldKey,
      drawer: compact ? Drawer(child: sidebar(inDrawer: true)) : null,
      body: Row(
        children: [
          if (!compact)
            AnimatedContainer(
              duration: const Duration(milliseconds: 180),
              width: collapsed ? 72 : 240,
              child: sidebar(inDrawer: false),
            ),
          Expanded(
            child: Column(
              children: [
                _TopBar(
                  appState: widget.appState,
                  selectedGroup: selectedGroup,
                  selectedPage: selected,
                  allGroups: groups,
                  onSelectPage: (page) =>
                      widget.appState.selectPage(pages.indexOf(page)),
                  compact: compact,
                  onToggleSidebar: compact
                      ? () => _scaffoldKey.currentState?.openDrawer()
                      : () => setState(() => collapsed = !collapsed),
                ),
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: selected.builder(context),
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

class _Sidebar extends StatelessWidget {
  const _Sidebar({
    required this.groups,
    required this.selectedGroup,
    required this.selected,
    required this.collapsed,
    required this.onSelected,
    required this.onToggle,
    required this.onLogout,
  });

  final List<ShellPageGroup> groups;
  final ShellPageGroup selectedGroup;
  final ShellPage selected;
  final bool collapsed;
  final ValueChanged<ShellPage> onSelected;
  final VoidCallback onToggle;
  final VoidCallback onLogout;

  @override
  Widget build(BuildContext context) {
    return Container(
      color: const Color(0xff8a1a1a),
      child: SafeArea(
        child: Column(
          children: [
            SizedBox(
              height: 76,
              child: Center(
                child: collapsed
                    ? Container(
                        width: 42,
                        height: 42,
                        alignment: Alignment.center,
                        decoration: BoxDecoration(
                          color: const Color(0xffad1919),
                          borderRadius: BorderRadius.circular(10),
                          boxShadow: const [
                            BoxShadow(
                              color: Color(0x33000000),
                              blurRadius: 4,
                            ),
                          ],
                        ),
                        child: const Text(
                          '管',
                          style: TextStyle(
                            color: Colors.white,
                            fontWeight: FontWeight.w800,
                            fontSize: 20,
                          ),
                        ),
                      )
                    : Row(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Container(
                            width: 38,
                            height: 38,
                            alignment: Alignment.center,
                            decoration: BoxDecoration(
                              color: const Color(0xffad1919),
                              borderRadius: BorderRadius.circular(8),
                            ),
                            child: const Text(
                              '管',
                              style: TextStyle(
                                color: Colors.white,
                                fontWeight: FontWeight.w900,
                                fontSize: 18,
                              ),
                            ),
                          ),
                          const SizedBox(width: 10),
                          const Column(
                            mainAxisAlignment: MainAxisAlignment.center,
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                'OpenDine',
                                style: TextStyle(
                                  color: Colors.white,
                                  fontWeight: FontWeight.w900,
                                  fontSize: 16,
                                  letterSpacing: 0.5,
                                ),
                              ),
                              SizedBox(height: 2),
                              Text(
                                '数字化运营与财务平台',
                                style: TextStyle(
                                  color: Colors.white70,
                                  fontSize: 11,
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
              ),
            ),
            const Divider(color: Colors.white12, height: 1),
            Expanded(
              child: ListView(
                padding: const EdgeInsets.symmetric(vertical: 6),
                children: [
                  for (final group in groups)
                    if (collapsed)
                      for (final page in group.pages)
                        Tooltip(
                          message: '${group.title} · ${page.title}',
                          preferBelow: false,
                          child: Padding(
                            padding: const EdgeInsets.symmetric(
                              vertical: 4,
                              horizontal: 8,
                            ),
                            child: IconButton(
                              icon: Icon(
                                page.icon,
                                color: page == selected
                                    ? const Color(0xffffbf2f)
                                    : Colors.white70,
                              ),
                              style: page == selected
                                  ? IconButton.styleFrom(
                                      backgroundColor: const Color(0xff5c0d0d),
                                    )
                                  : null,
                              onPressed: () => onSelected(page),
                            ),
                          ),
                        )
                    else
                      Theme(
                        data: Theme.of(context).copyWith(
                          dividerColor: Colors.transparent,
                        ),
                        child: ExpansionTile(
                          key: PageStorageKey('group-${group.title}'),
                          initiallyExpanded: group.pages.contains(selected),
                          leading: Icon(group.icon, color: Colors.white, size: 20),
                          title: Text(
                            group.title,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 14,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          iconColor: Colors.white70,
                          collapsedIconColor: Colors.white60,
                          childrenPadding: const EdgeInsets.only(bottom: 6),
                          children: [
                            for (final page in group.pages)
                              _MenuTile(
                                page: page,
                                selected: page == selected,
                                onTap: onSelected,
                              ),
                          ],
                        ),
                      ),
                ],
              ),
            ),
            const Divider(color: Colors.white12, height: 1),
            _FooterButton(
              collapsed: collapsed,
              icon: collapsed
                  ? Icons.keyboard_double_arrow_right
                  : Icons.keyboard_double_arrow_left,
              label: collapsed ? '展开' : '收起侧栏',
              onTap: onToggle,
            ),
            _FooterButton(
              collapsed: collapsed,
              icon: Icons.logout,
              label: '退出登录',
              onTap: onLogout,
            ),
          ],
        ),
      ),
    );
  }
}

class _MenuTile extends StatelessWidget {
  const _MenuTile({
    required this.page,
    required this.selected,
    required this.onTap,
  });

  final ShellPage page;
  final bool selected;
  final ValueChanged<ShellPage> onTap;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 2),
      child: Material(
        color: selected ? const Color(0xff5c0d0d) : Colors.transparent,
        borderRadius: BorderRadius.circular(8),
        child: InkWell(
          borderRadius: BorderRadius.circular(8),
          onTap: () => onTap(page),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
            child: Row(
              children: [
                Icon(
                  page.icon,
                  size: 17,
                  color: selected ? const Color(0xffffbf2f) : Colors.white70,
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    page.title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      color: selected
                          ? Colors.white
                          : Colors.white.withValues(alpha: 0.85),
                      fontSize: 13,
                      fontWeight: selected ? FontWeight.w800 : FontWeight.w500,
                    ),
                  ),
                ),
                if (selected)
                  Container(
                    width: 6,
                    height: 6,
                    decoration: const BoxDecoration(
                      color: Color(0xffffbf2f),
                      shape: BoxShape.circle,
                    ),
                  ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _FooterButton extends StatelessWidget {
  const _FooterButton({
    required this.collapsed,
    required this.icon,
    required this.label,
    required this.onTap,
  });

  final bool collapsed;
  final IconData icon;
  final String label;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return ListTile(
      dense: true,
      leading: Icon(icon, color: Colors.white),
      title: collapsed
          ? null
          : Text(label, style: const TextStyle(color: Colors.white)),
      onTap: onTap,
    );
  }
}

class _TopBar extends StatelessWidget {
  const _TopBar({
    required this.appState,
    required this.selectedGroup,
    required this.selectedPage,
    required this.allGroups,
    required this.onSelectPage,
    required this.onToggleSidebar,
    required this.compact,
  });

  final AppState appState;
  final ShellPageGroup selectedGroup;
  final ShellPage selectedPage;
  final List<ShellPageGroup> allGroups;
  final ValueChanged<ShellPage> onSelectPage;
  final VoidCallback onToggleSidebar;
  final bool compact;

  void _openQuickSearch(BuildContext context) {
    showDialog<void>(
      context: context,
      builder: (context) => _QuickSearchDialog(
        allGroups: allGroups,
        onSelectPage: onSelectPage,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
      decoration: const BoxDecoration(
        color: Colors.white,
        border: Border(bottom: BorderSide(color: Color(0xffe5e7eb))),
      ),
      child: Row(
        children: [
          IconButton(
            tooltip: '切换侧栏',
            onPressed: onToggleSidebar,
            icon: Icon(compact ? Icons.menu : Icons.menu_open, size: 20),
          ),
          const SizedBox(width: 4),
          Expanded(
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 8,
                      vertical: 3,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xfff3f4f6),
                      borderRadius: BorderRadius.circular(6),
                      border: Border.all(color: const Color(0xffe5e7eb)),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          selectedGroup.icon,
                          size: 14,
                          color: const Color(0xff4b5563),
                        ),
                        const SizedBox(width: 4),
                        Text(
                          '【${selectedGroup.title}】',
                          style: const TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.w700,
                            color: Color(0xff374151),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const Padding(
                    padding: EdgeInsets.symmetric(horizontal: 6),
                    child: Icon(
                      Icons.chevron_right,
                      size: 15,
                      color: Color(0xff9ca3af),
                    ),
                  ),
                  Icon(
                    selectedPage.icon,
                    size: 17,
                    color: const Color(0xffad1919),
                  ),
                  const SizedBox(width: 5),
                  Text(
                    selectedPage.title,
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.w800,
                      color: const Color(0xff111827),
                    ),
                  ),
                ],
              ),
            ),
          ),
          if (!compact) IconButton(
            tooltip: '全局功能快速检索',
            icon: const Icon(Icons.search, size: 20, color: Color(0xff6b7280)),
            onPressed: () => _openQuickSearch(context),
          ),
          const SizedBox(width: 6),
          if (!selectedPage.tenantScoped && appState.shops.isEmpty)
            const Chip(label: Text('未返回可访问门店'))
          else if (!selectedPage.tenantScoped) () {
            final uniqueShops = <int, ShopSummary>{};
            for (final s in appState.shops) {
              if (s.id > 0) uniqueShops.putIfAbsent(s.id, () => s);
            }
            if (uniqueShops.isEmpty) return const Chip(label: Text('未返回可访问门店'));
            final selectedId = uniqueShops.containsKey(appState.currentShopId)
                ? appState.currentShopId
                : uniqueShops.keys.first;
            return ConstrainedBox(
              constraints: const BoxConstraints(minWidth: 100, maxWidth: 180),
              child: DropdownButtonFormField<int>(
                key: ValueKey(selectedId),
                initialValue: selectedId,
                isExpanded: true,
                decoration: const InputDecoration(labelText: '当前门店'),
                items: [
                  for (final shop in uniqueShops.values)
                    DropdownMenuItem(
                      value: shop.id,
                      child: Text(
                        '${shop.name}${shop.code.isEmpty ? '' : ' (${shop.code})'}',
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                ],
                onChanged: (id) {
                  if (id != null) {
                    WidgetsBinding.instance.addPostFrameCallback((_) {
                      appState.selectShop(id);
                    });
                  }
                },
              ),
            );
          }(),
          const SizedBox(width: 8),
          if (!compact) Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
            decoration: BoxDecoration(
              color: const Color(0xfffff1ed),
              borderRadius: BorderRadius.circular(16),
              border: Border.all(color: const Color(0xffffdcd3)),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                const Icon(
                  Icons.account_circle,
                  size: 18,
                  color: Color(0xffed3d08),
                ),
                const SizedBox(width: 5),
                Text(
                  appState.currentDisplayName.isNotEmpty
                      ? appState.currentDisplayName
                      : (appState.currentRealName.isNotEmpty
                          ? appState.currentRealName
                          : (appState.currentActorName ?? '管理员')),
                  style: const TextStyle(
                    fontWeight: FontWeight.w700,
                    fontSize: 12,
                    color: Color(0xff2d2d2f),
                  ),
                ),
                if (appState.currentJobTitle.isNotEmpty) ...[
                  const SizedBox(width: 4),
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 5,
                      vertical: 2,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xffed3d08),
                      borderRadius: BorderRadius.circular(4),
                    ),
                    child: Text(
                      appState.currentJobTitle,
                      style: const TextStyle(
                        fontSize: 10,
                        color: Colors.white,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(width: 8),
          if (!compact) Chip(
            avatar: const Icon(Icons.verified_user_outlined, size: 16),
            label: Text(appState.scope),
          ),
        ],
      ),
    );
  }
}

class _QuickSearchDialog extends StatefulWidget {
  const _QuickSearchDialog({
    required this.allGroups,
    required this.onSelectPage,
  });

  final List<ShellPageGroup> allGroups;
  final ValueChanged<ShellPage> onSelectPage;

  @override
  State<_QuickSearchDialog> createState() => _QuickSearchDialogState();
}

class _QuickSearchDialogState extends State<_QuickSearchDialog> {
  final controller = TextEditingController();
  String keyword = '';

  @override
  void dispose() {
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final kw = keyword.trim().toLowerCase();
    final matches = <({ShellPageGroup group, ShellPage page})>[];
    for (final group in widget.allGroups) {
      for (final page in group.pages) {
        if (kw.isEmpty ||
            page.title.toLowerCase().contains(kw) ||
            group.title.toLowerCase().contains(kw)) {
          matches.add((group: group, page: page));
        }
      }
    }

    return Dialog(
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 520, maxHeight: 560),
        child: Padding(
          padding: const EdgeInsets.all(18),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Icon(Icons.travel_explore, color: Color(0xffad1919)),
                  const SizedBox(width: 8),
                  Text(
                    '功能模块快速检索与直达',
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 14),
              TextField(
                controller: controller,
                autofocus: true,
                onChanged: (val) => setState(() => keyword = val),
                decoration: InputDecoration(
                  hintText: '输入功能名称或业务域（如：日结、订单、菜品、优惠券）',
                  prefixIcon: const Icon(Icons.search),
                  suffixIcon: keyword.isNotEmpty
                      ? IconButton(
                          icon: const Icon(Icons.clear, size: 18),
                          onPressed: () {
                            controller.clear();
                            setState(() => keyword = '');
                          },
                        )
                      : null,
                ),
              ),
              const SizedBox(height: 12),
              Expanded(
                child: matches.isEmpty
                    ? const Center(
                        child: Text(
                          '未找到匹配的功能模块',
                          style: TextStyle(color: Colors.grey),
                        ),
                      )
                    : ListView.separated(
                        itemCount: matches.length,
                        separatorBuilder: (_, _) => const Divider(height: 1),
                        itemBuilder: (context, index) {
                          final item = matches[index];
                          return ListTile(
                            leading: Container(
                              padding: const EdgeInsets.all(8),
                              decoration: BoxDecoration(
                                color: const Color(0xfffef2f2),
                                borderRadius: BorderRadius.circular(8),
                              ),
                              child: Icon(
                                item.page.icon,
                                color: const Color(0xffad1919),
                                size: 20,
                              ),
                            ),
                            title: Text(
                              item.page.title,
                              style: const TextStyle(fontWeight: FontWeight.w700),
                            ),
                            subtitle: Text(
                              '所属业务域：${item.group.title}',
                              style: const TextStyle(
                                fontSize: 12,
                                color: Colors.grey,
                              ),
                            ),
                            trailing: const Icon(
                              Icons.arrow_forward_ios,
                              size: 14,
                              color: Colors.grey,
                            ),
                            onTap: () {
                              Navigator.pop(context);
                              widget.onSelectPage(item.page);
                            },
                          );
                        },
                      ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

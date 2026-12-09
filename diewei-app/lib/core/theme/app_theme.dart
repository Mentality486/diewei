import 'package:material_ui/material_ui.dart';

/// 主题。
///
/// 品牌调性：克制、安静、不喧哗。所以——
///   * 单一强调色（靛青），不做渐变、不做发光；
///   * 圆角中等（12），不做胶囊按钮；
///   * 字号层级靠字重区分，不靠放大；
/// 不用 Material 默认的紫色（seed 会带出一整套高饱和配色，与「让智能持续进化」的
/// 克制感相反）。
class AppTheme {
  const AppTheme._();

  /// 品牌主色。选靛青而非蓝：#3F51B5 系在深色背景上仍可读，
  /// 且不像电商蓝那样有「促销感」。
  static const Color _seed = Color(0xFF3F51B5);

  /// 页面留白基准。所有间距用 4 的倍数，避免出现 13、17 这类随手值。
  static const double gap = 16;
  static const double gapSmall = 8;
  static const double gapLarge = 24;
  static const double radius = 12;

  /// 随包发布的中文字体族名，与 `pubspec.yaml` 的 `fonts:` 声明一致。
  ///
  /// 不靠系统字体：Web 端 CanvasKit 根本不读系统字体，缺字形时会去
  /// fonts.gstatic.com 按需下载，而该域名在国内实测不可达——表现就是
  /// 页面上个别汉字变成方框（首版首页的「忆」「段」）。
  /// 设成全局 fontFamily 而不是 fallback 列表：本 App 以中文为主，
  /// 让拉丁字符也走同一套字体，可以避免中英混排时基线/字重不一致。
  static const String fontFamily = 'DieweiSans';

  static ThemeData light() => _build(Brightness.light);

  static ThemeData dark() => _build(Brightness.dark);

  static ThemeData _build(Brightness brightness) {
    final scheme = ColorScheme.fromSeed(
      seedColor: _seed,
      brightness: brightness,
    );

    return ThemeData(
      useMaterial3: true,
      fontFamily: fontFamily,
      // 兜底列表：万一某字不在随包字体里，也先试系统中文族，
      // 而不是让 CanvasKit 去联网抓 Noto。
      fontFamilyFallback: const ['Noto Sans SC', 'Noto Sans CJK SC', 'sans-serif'],
      colorScheme: scheme,
      scaffoldBackgroundColor: scheme.surface,
      // 关掉水波纹上的高光叠加：深色主题下 Material 默认的 splash 偏亮，
      // 点一下像闪了一下
      splashFactory: InkSparkle.splashFactory,
      appBarTheme: AppBarTheme(
        centerTitle: false,
        elevation: 0,
        scrolledUnderElevation: 0.5,
        backgroundColor: scheme.surface,
        foregroundColor: scheme.onSurface,
        titleTextStyle: TextStyle(
          fontSize: 18,
          fontWeight: FontWeight.w600,
          color: scheme.onSurface,
        ),
      ),
      cardTheme: CardThemeData(
        elevation: 0,
        margin: EdgeInsets.zero,
        // 卡片不用纯 surface：与页面底色同色时，靠一条描边撑起层级会显得「薄」。
        // surfaceContainerLow 只是比底色深一档，明暗两套主题都自带对比。
        color: scheme.surfaceContainerLow,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(radius),
          side: BorderSide(color: scheme.outlineVariant),
        ),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size.fromHeight(48),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(radius),
          ),
          textStyle: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size.fromHeight(48),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(radius),
          ),
        ),
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: scheme.surfaceContainerHighest.withValues(alpha: 0.4),
        contentPadding: const EdgeInsets.symmetric(
          horizontal: 16,
          vertical: 14,
        ),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(radius),
          borderSide: BorderSide.none,
        ),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(radius),
          borderSide: BorderSide(color: scheme.outlineVariant),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(radius),
          borderSide: BorderSide(color: scheme.primary, width: 1.5),
        ),
        errorBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(radius),
          borderSide: BorderSide(color: scheme.error),
        ),
      ),
      listTileTheme: const ListTileThemeData(
        contentPadding: EdgeInsets.symmetric(horizontal: gap),
      ),
      dividerTheme: DividerThemeData(
        color: scheme.outlineVariant,
        thickness: 0.5,
        space: 0.5,
      ),
      // 底部导航：压低高度（默认 80 在手机上占掉太多正文），选中态用主色的
      // container 弱填充而不是高饱和主色，保持「安静」的调性。
      navigationBarTheme: NavigationBarThemeData(
        height: 64,
        backgroundColor: scheme.surface,
        surfaceTintColor: Colors.transparent,
        indicatorColor: scheme.primaryContainer,
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
        iconTheme: WidgetStateProperty.resolveWith(
          (states) => IconThemeData(
            size: 22,
            color: states.contains(WidgetState.selected)
                ? scheme.onPrimaryContainer
                : scheme.onSurfaceVariant,
          ),
        ),
        labelTextStyle: WidgetStateProperty.resolveWith(
          (states) => TextStyle(
            fontSize: 11.5,
            fontWeight: states.contains(WidgetState.selected)
                ? FontWeight.w600
                : FontWeight.w500,
            color: states.contains(WidgetState.selected)
                ? scheme.onSurface
                : scheme.onSurfaceVariant,
          ),
        ),
      ),
      // 弹窗与底部面板统一大圆角，与卡片/输入框的 12 形成层级：浮层比容器更圆。
      dialogTheme: DialogThemeData(
        backgroundColor: scheme.surfaceContainerHigh,
        surfaceTintColor: Colors.transparent,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
        ),
      ),
      bottomSheetTheme: BottomSheetThemeData(
        backgroundColor: scheme.surfaceContainerLow,
        surfaceTintColor: Colors.transparent,
        modalBackgroundColor: scheme.surfaceContainerLow,
        shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
        ),
      ),
      chipTheme: ChipThemeData(
        backgroundColor: scheme.surfaceContainerLow,
        side: BorderSide(color: scheme.outlineVariant),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(8),
        ),
        labelStyle: TextStyle(
          fontSize: 12.5,
          fontWeight: FontWeight.w500,
          color: scheme.onSurfaceVariant,
        ),
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      ),
      progressIndicatorTheme: ProgressIndicatorThemeData(
        color: scheme.primary,
        linearTrackColor: scheme.surfaceContainerHighest,
        circularTrackColor: scheme.surfaceContainerHighest,
      ),
      snackBarTheme: SnackBarThemeData(
        behavior: SnackBarBehavior.floating,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(radius),
        ),
      ),
    );
  }
}

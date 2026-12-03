import 'package:material_ui/material_ui.dart';

import 'app/app.dart';

void main() {
  // 这里不做任何 IO：初始化（读 token、决定首屏）放到 AppBootstrap 里，
  // 这样启动帧能立刻出现，而不是先黑屏等 SharedPreferences/Keychain。
  runApp(const DieweiApp());
}

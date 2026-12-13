"""项目工具抽屉接线的源码契约（无需 Android 构建环境）。"""
import re
import unittest
from pathlib import Path

from check_default_arg_wiring import close_paren, split_top


SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/aicode'
DRAWER = SRC / 'feature/plugin/presentation/drawer'


def call_args(source, name):
    source = re.sub(r'//[^\n]*', '', source)
    start = source.index(name + '(') + len(name)
    args = source[start + 1:close_paren(source, start)]
    return dict(part.strip().split(' = ', 1) for part in split_top(args) if part.strip())


class ProjectToolsDrawerWiringTest(unittest.TestCase):
    def setUp(self):
        self.drawer = call_args((SRC / 'AppNavigation.kt').read_text(), 'ProjectToolsDrawer')
        self.quick = call_args((DRAWER / 'ProjectToolsDrawer.kt').read_text(), 'WorkbenchQuickActions')

    def test_git_opens_existing_workbench_without_toggling_visible_pane(self):
        self.assertEqual(self.quick['onOpenGit'], 'onOpenGit')
        action = ' '.join(self.drawer['onOpenGit'].split())
        self.assertIn('rightDrawerState.close()', action)
        self.assertIn('if (!expanded || paneKind != WorkbenchPaneKind.GIT) { openWorkbench(WorkbenchPaneKind.GIT)', action)

    def test_drawer_handoff_uses_same_confirmation_handle(self):
        self.assertIn('handoffDialogs.confirm(target.id)', self.drawer['onHandoff'])
        self.assertIn('agentViewModel.currentSessionId.value == target.id', self.drawer['onHandoff'])
        self.assertNotIn('performHandoff', self.drawer['onHandoff'])
        self.assertEqual(call_args((SRC / 'AppNavigation.kt').read_text(), 'AIChatPanel')['handoffDialogs'], 'handoffDialogs')
        self.assertEqual(self.quick['onHandoff'], 'onHandoff')
        rows = (DRAWER / 'WorkbenchQuickActions.kt').read_text()
        self.assertRegex(rows, r'(?s)if\s*\(onHandoff != null\)\s*\{[^{}]*onClick = onHandoff')


if __name__ == '__main__':
    unittest.main()

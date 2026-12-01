"""底部弹窗统一改造的 UI 快速验证脚本（已封存，只读参考，不再迭代）。

用途：在 MuMu 模拟器上驱动 App，逐个打开 5 个底部弹窗入口，断言标题节点存在并截图留证。
前置：模拟器已连接；设备内存在 /sdcard/阅读/测试备份.zip（书架为空时自动恢复）。
用法：
    python tools/verify_bottom_sheets.py --skip-install --checks homepage,category,calendar,block,book
    python tools/verify_bottom_sheets.py --adb <adb 路径> --device <序列号> --package <包名>
输出：--out 目录（默认临时目录）下的 report.json 与 *.png；退出码 0 表示全部 PASS。

本脚本是《UI 脚本验证规范》（docs/project-rules/ui-script-testing-rules.md）的参考实现。
默认 adb 路径与设备地址是作者本机环境（MuMu），复用前按实际环境传参，不要依赖默认值。
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from xml.etree import ElementTree as ET

DEFAULT_ADB = Path(r"D:\MuMuPlayer\nx_main\adb.exe")
DEFAULT_DEVICE = "127.0.0.1:7555"
PACKAGE = "io.legado.app.yuedu.debug"
BACKUP_PATH = "/sdcard/阅读/测试备份.zip"
MAIN_ACTIVITY = f"{PACKAGE}/io.legado.app.ui.main.MainActivity"
WELCOME_ACTIVITY = f"{PACKAGE}/io.legado.app.ui.welcome.WelcomeActivity"
READ_RECORD_ACTIVITY = f"{PACKAGE}/io.legado.app.ui.book.readRecord.ReadRecordActivity"
SEARCH_ACTIVITY = f"{PACKAGE}/io.legado.app.ui.book.search.SearchActivity"
APK_DIR = Path(__file__).resolve().parents[1] / "app" / "build" / "outputs" / "apk" / "appMax" / "debug"


class VerifyError(RuntimeError):
    pass


@dataclass(frozen=True)
class UiNode:
    text: str
    desc: str
    bounds: tuple[int, int, int, int]
    clickable: bool
    long_clickable: bool

    @property
    def center(self) -> tuple[int, int]:
        left, top, right, bottom = self.bounds
        return (left + right) // 2, (top + bottom) // 2

    def matches(self, values: list[str], exact: bool = False) -> bool:
        haystacks = [self.text, self.desc]
        for value in values:
            needle = value.strip().lower()
            if not needle:
                continue
            for haystack in haystacks:
                candidate = haystack.strip().lower()
                if not candidate:
                    continue
                if candidate == needle if exact else needle in candidate:
                    return True
        return False


class AdbUi:
    def __init__(self, adb: Path, device: str, out: Path, package: str, timeout: float) -> None:
        self.adb = adb
        self.device = device
        self.out = out
        self.package = package
        self.timeout = timeout
        self.width, self.height = self.screen_size()

    def _command(self, args: list[str], raw: bool = False) -> list[str]:
        command = [str(self.adb)]
        if not raw:
            command.extend(["-s", self.device])
        command.extend(args)
        return command

    def run(self, args: list[str], raw: bool = False, check: bool = True) -> subprocess.CompletedProcess[str]:
        try:
            result = subprocess.run(
                self._command(args, raw),
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=self.timeout,
            )
        except FileNotFoundError as exc:
            raise VerifyError(f"adb 不存在: {self.adb}") from exc
        except subprocess.TimeoutExpired as exc:
            raise VerifyError(f"adb 命令超时: {' '.join(args)}") from exc
        if check and result.returncode != 0:
            message = (result.stdout + result.stderr).strip()
            raise VerifyError(f"adb 命令失败: {' '.join(args)}\n{message}")
        return result

    def shell(self, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
        return self.run(["shell", *args], check=check)

    def screen_size(self) -> tuple[int, int]:
        result = self.shell("wm", "size")
        for line in result.stdout.splitlines():
            if "Physical size:" in line:
                size = line.split(":", 1)[1].strip()
                width, height = size.split("x", 1)
                return int(width), int(height)
        return 1920, 1080

    def connect(self) -> None:
        self.run(["connect", self.device], raw=True, check=False)
        result = self.run(["devices"], raw=True)
        for line in result.stdout.splitlines()[1:]:
            parts = line.split()
            if len(parts) >= 2 and parts[0] == self.device and parts[1] == "device":
                self.refresh_size_from_dump()
                return
        raise VerifyError(f"设备未连接: {self.device}\n{result.stdout}")

    def refresh_size_from_dump(self) -> None:
        try:
            nodes = self.dump()
        except VerifyError:
            return
        if not nodes:
            return
        width = max(node.bounds[2] for node in nodes)
        height = max(node.bounds[3] for node in nodes)
        if width > 0 and height > 0:
            self.width, self.height = width, height

    def install(self, apk: Path) -> None:
        if not apk.exists():
            raise VerifyError(f"APK 不存在: {apk}")
        result = self.run(["install", "-r", str(apk)], check=False)
        output = result.stdout + result.stderr
        if "Incremental installation not allowed" in output:
            result = self.run(["install", "-r", str(apk)], check=False)
            output = result.stdout + result.stderr
        if result.returncode != 0 or "Success" not in output:
            raise VerifyError(f"APK 安装失败: {apk}\n{output}")

    def start(self, component: str) -> None:
        self.shell("am", "start", "-n", component)

    def press_back(self) -> None:
        self.shell("input", "keyevent", "4")
        time.sleep(0.4)

    def dump(self) -> list[UiNode]:
        local = self.out / "window.xml"
        for _ in range(4):
            self.shell("uiautomator", "dump", "/sdcard/window.xml", check=False)
            if local.exists():
                local.unlink()
            pulled = self.run(["pull", "/sdcard/window.xml", str(local)], check=False)
            if pulled.returncode == 0 and local.exists():
                try:
                    root = ET.parse(local).getroot()
                except ET.ParseError:
                    time.sleep(0.3)
                    continue
                nodes: list[UiNode] = []
                for node in root.iter("node"):
                    bounds = node.attrib.get("bounds", "")
                    match = re_bounds.match(bounds)
                    if not match:
                        continue
                    nodes.append(
                        UiNode(
                            text=node.attrib.get("text", ""),
                            desc=node.attrib.get("content-desc", ""),
                            bounds=tuple(int(value) for value in match.groups()),
                            clickable=node.attrib.get("clickable") == "true",
                            long_clickable=node.attrib.get("long-clickable") == "true",
                        )
                    )
                return nodes
            time.sleep(0.3)
        raise VerifyError("uiautomator dump 失败")

    def find(self, nodes: list[UiNode], values: list[str], exact: bool = False) -> UiNode | None:
        for node in nodes:
            if node.matches(values, exact):
                return node
        return None

    def wait(
        self,
        values: list[str],
        timeout: float = 10,
        exact: bool = False,
        predicate=None,
    ) -> UiNode:
        deadline = time.monotonic() + timeout
        last_texts: list[str] = []
        while time.monotonic() < deadline:
            nodes = self.dump()
            last_texts = [node.text for node in nodes if node.text][:12]
            found = self.find(nodes, values, exact)
            if found is not None and (predicate is None or predicate(found)):
                return found
            time.sleep(0.3)
        raise VerifyError(f"等待控件超时: {' / '.join(values)}；当前文本: {last_texts}")

    def tap_node(self, node: UiNode) -> None:
        x, y = node.center
        self.shell("input", "tap", str(x), str(y))
        time.sleep(0.4)

    def long_press_node(self, node: UiNode) -> None:
        x, y = node.center
        self.shell("input", "swipe", str(x), str(y), str(x), str(y), "800")
        time.sleep(0.4)

    def tap(self, values: list[str], timeout: float = 10, exact: bool = False) -> UiNode:
        node = self.wait(values, timeout, exact)
        self.tap_node(node)
        return node

    def long_press(self, values: list[str], timeout: float = 10, exact: bool = False) -> UiNode:
        node = self.wait(values, timeout, exact)
        self.long_press_node(node)
        return node

    def scroll_until(self, values: list[str], timeout: float = 15, exact: bool = False, predicate=None) -> UiNode:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            nodes = self.dump()
            found = self.find(nodes, values, exact)
            if found is not None and (predicate is None or predicate(found)):
                return found
            start_y = int(self.height * 0.86)
            end_y = int(self.height * 0.40)
            self.shell("input", "swipe", str(self.width // 2), str(start_y), str(self.width // 2), str(end_y), "700")
            time.sleep(0.3)
        raise VerifyError(f"滚动后仍未找到: {' / '.join(values)}")

    def scroll_to_top(self, swipes: int = 30) -> None:
        for _ in range(swipes):
            start_y = int(self.height * 0.40)
            end_y = int(self.height * 0.86)
            self.shell("input", "swipe", str(self.width // 2), str(start_y), str(self.width // 2), str(end_y), "700")
            time.sleep(0.2)

    def screenshot(self, name: str) -> Path:
        remote = f"/sdcard/{name}"
        local = self.out / name
        self.shell("screencap", "-p", remote)
        result = self.run(["pull", remote, str(local)], check=False)
        if result.returncode != 0 or not local.exists():
            raise VerifyError(f"截图失败: {name}")
        return local

    def open_main(self) -> None:
        tabs = ["书架", "首页", "发现", "订阅", "我的"]
        self.start(WELCOME_ACTIVITY)
        self.dismiss_startup_dialogs()
        try:
            self.wait(tabs, timeout=10)
            return
        except VerifyError:
            pass
        for _ in range(6):
            if self.find(self.dump(), tabs, exact=True) is not None:
                break
            self.press_back()
            time.sleep(0.3)
            self.dismiss_startup_dialogs()
        if self.find(self.dump(), tabs, exact=True) is None:
            self.start(MAIN_ACTIVITY)
            self.wait(tabs, timeout=15)

    def dismiss_startup_dialogs(self) -> None:
        for _ in range(6):
            nodes = self.dump()
            texts = [node.text for node in nodes if node.text]
            joined = " ".join(texts)
            if "同意" in texts and ("隐私" in joined or "协议" in joined):
                self.tap(["同意"], timeout=2, exact=True)
                continue
            if "取消" in texts and ("WebDav" in joined or "webdav" in joined or "备份" in joined):
                self.tap(["取消"], timeout=2, exact=True)
                continue
            if "关闭" in texts and "公告" in joined:
                self.tap(["关闭"], timeout=2, exact=True)
                continue
            if "允许" in texts and "权限" in joined:
                self.tap(["允许"], timeout=2, exact=True)
                continue
            if "文件选择" in texts and "自带文件选择器" not in texts and "选择恢复文件" not in texts:
                self.press_back()
                continue
            return

    def backup_exists(self) -> bool:
        result = self.shell("test", "-f", f'"{BACKUP_PATH}"', check=False)
        return result.returncode == 0

    def first_book_node(self) -> UiNode | None:
        nodes = self.dump()
        for node in nodes:
            label = node.text or node.desc
            top = node.bounds[1]
            if node.long_clickable and label and int(self.height * 0.15) < top < int(self.height * 0.88):
                return node
        return None

    def restore_backup(self) -> None:
        if not self.backup_exists():
            raise VerifyError(f"模拟器内备份不存在: {BACKUP_PATH}")
        self.open_main()
        self.tap(["我的"], timeout=8, exact=True)
        target = self.scroll_until(["备份与恢复", "Backup & Restore"], timeout=18)
        self.tap_node(target)
        self.scroll_to_top()
        restore = self.scroll_until(["恢复", "Restore"], timeout=25, exact=True)
        self.long_press_node(restore)
        self.dismiss_startup_dialogs()
        built_in = self.wait(["自带文件选择器"], timeout=8, exact=True)
        self.tap_node(built_in)
        self.scroll_to_top()
        sdcard = self.scroll_until(["sdcard"], timeout=18, exact=True)
        self.tap_node(sdcard)
        self.scroll_to_top()
        folder = self.scroll_until(["阅读"], timeout=20, exact=True)
        self.tap_node(folder)
        self.scroll_to_top()
        archive = self.scroll_until(["测试备份.zip"], timeout=20)
        self.tap_node(archive)
        self.tap(["确定", "OK"], timeout=8, exact=True)
        try:
            self.tap(["全选", "Select all"], timeout=8)
        except VerifyError:
            pass
        confirm = self.find(self.dump(), ["确定", "恢复", "Restore"])
        if confirm is not None:
            self.tap_node(confirm)
        time.sleep(4)
        self.open_main()
        self.tap(["书架"], timeout=8, exact=True)
        if self.first_book_node() is None:
            raise VerifyError("恢复备份后书架仍为空")


re_bounds = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def latest_apk(explicit: str | None) -> Path:
    if explicit:
        return Path(explicit)
    candidates = sorted(APK_DIR.glob("*.apk"), key=lambda path: path.stat().st_mtime, reverse=True)
    if not candidates:
        raise VerifyError(f"找不到 APK: {APK_DIR}")
    return candidates[0]


def verify_homepage(ui: AdbUi) -> str:
    ui.open_main()
    ui.tap(["首页"], timeout=8, exact=True)
    ui.tap(["模块管理", "Module Management"], timeout=8)
    title = ui.wait(["首页模块管理", "首页模块", "Homepage Module Management"], timeout=10)
    ui.screenshot("01_homepage_module_manage.png")
    return f"首页模块管理标题: {title.text or title.desc}"


def verify_category(ui: AdbUi) -> str:
    if ui.find(ui.dump(), ["首页模块管理", "首页模块"]) is None:
        verify_homepage(ui)
    ui.tap(["书源模块", "书源", "Book source"], timeout=10)
    ui.wait(["添加书源", "书源"], timeout=10)
    ui.tap(["全部分类", "选择分类", "Select Category"], timeout=10)
    title = ui.wait(["选择分类", "Select Category"], timeout=10)
    ui.screenshot("02_category_select.png")
    ui.press_back()
    return f"分类选择标题: {title.text or title.desc}"


def verify_calendar(ui: AdbUi) -> str:
    ui.start(READ_RECORD_ACTIVITY)
    ui.dismiss_startup_dialogs()
    ui.tap(["日历", "Calendar"], timeout=12, exact=True)
    title = ui.wait(["阅读日历", "Reading Calendar"], timeout=10)
    ui.screenshot("03_reading_calendar.png")
    ui.press_back()
    return f"阅读日历标题: {title.text or title.desc}"


def verify_block_rule(ui: AdbUi) -> str:
    ui.start(SEARCH_ACTIVITY)
    ui.dismiss_startup_dialogs()
    ui.tap(["更多选项", "More options"], timeout=12, exact=True)
    ui.tap(["屏蔽规则", "Block Rules"], timeout=8, exact=True)
    title = ui.wait(["屏蔽规则", "Block Rules"], timeout=10, exact=True)
    ui.screenshot("04_block_rule_config.png")
    ui.press_back()
    ui.press_back()
    return f"屏蔽规则标题: {title.text or title.desc}"


def verify_book(ui: AdbUi) -> str:
    ui.open_main()
    ui.tap(["书架"], timeout=8, exact=True)
    deadline = time.monotonic() + 10
    book = None
    while time.monotonic() < deadline and book is None:
        book = ui.first_book_node()
        if book is None:
            time.sleep(0.3)
    if book is None:
        raise VerifyError("书架没有可长按的书籍")
    ui.long_press_node(book)
    action = ui.wait(["加入书架", "查看详情", "Add to bookshelf", "View details"], timeout=10)
    ui.screenshot("05_book_bottom_sheet.png")
    ui.press_back()
    return f"书籍面板操作项: {action.text or action.desc}"


CHECKS = {
    "homepage": verify_homepage,
    "category": verify_category,
    "calendar": verify_calendar,
    "block": verify_block_rule,
    "book": verify_book,
}


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="验证统一后的 Compose 底部弹窗")
    parser.add_argument("--adb", default=str(DEFAULT_ADB))
    parser.add_argument("--device", default=DEFAULT_DEVICE)
    parser.add_argument("--package", default=PACKAGE)
    parser.add_argument("--apk")
    parser.add_argument("--out", default=str(Path(tempfile.gettempdir()) / "legado-bottom-sheet-verify"))
    parser.add_argument("--skip-install", action="store_true")
    parser.add_argument("--skip-restore", action="store_true")
    parser.add_argument("--checks", default="homepage,category,calendar,block,book")
    parser.add_argument("--timeout", type=float, default=120)
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    results: list[dict[str, str]] = []

    try:
        ui = AdbUi(Path(args.adb), args.device, out, args.package, args.timeout)
        ui.connect()
        if not args.skip_install:
            ui.install(latest_apk(args.apk))
        if not args.skip_restore:
            ui.open_main()
            ui.tap(["书架"], timeout=8, exact=True)
            if ui.first_book_node() is None:
                ui.restore_backup()

        for name in [item.strip() for item in args.checks.split(",") if item.strip()]:
            if name not in CHECKS:
                raise VerifyError(f"未知检查项: {name}")
            try:
                detail = CHECKS[name](ui)
                results.append({"name": name, "status": "PASS", "detail": detail})
                print(f"PASS {name}: {detail}")
            except VerifyError as exc:
                results.append({"name": name, "status": "FAIL", "detail": str(exc)})
                print(f"FAIL {name}: {exc}")
    except VerifyError as exc:
        results.append({"name": "setup", "status": "FAIL", "detail": str(exc)})
        print(f"FAIL setup: {exc}")

    report = out / "report.json"
    report.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"报告: {report}")
    screenshots = sorted(out.glob("*.png"))
    for screenshot in screenshots:
        print(f"截图: {screenshot}")
    return 0 if results and all(item["status"] == "PASS" for item in results) else 1


if __name__ == "__main__":
    sys.exit(main())

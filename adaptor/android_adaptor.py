# cython: language_level=3
import io
import os
import platform
import subprocess
import time
from typing import Tuple, Optional

from PIL import Image
from adb_shell import exceptions
from adb_shell.adb_device import AdbDeviceTcp
from adb_shell.auth.sign_pythonrsa import PythonRSASigner

from adaptor.base_adaptor import DeviceAdaptor
from conf import conf
from conf.conf import log


class AndroidAdaptor(DeviceAdaptor):
    def __init__(self):
        super().__init__()
        self.device = None
        self.base_width = 1080
        self.base_height = 1920
        self.adb_path = os.path.join(conf.application_path, "platform-tools")
        os.environ["PATH"] += os.pathsep + self.adb_path

    def connect(self):
        try:
            self.device = AdbDeviceTcp('localhost', conf.adb_port(), default_transport_timeout_s=10.)
            with open(conf.private_key) as f:
                private_key = f.read()
            with open(conf.public_key) as f:
                public_key = f.read()
            signer = PythonRSASigner(public_key, private_key)
            if self.device.connect(rsa_keys=[signer], auth_timeout_s=3):
                pass
            else:
                log.error("connect failed")
        except ConnectionRefusedError:
            log.error("connect refused")
        finally:
            if not self.device.available:
                log.error("connect failed")

    def is_app_running(self, package_name: str = None) -> bool:
        if package_name is None:
            package_name = conf.get_app_package()
        r = self.device.shell("dumpsys window", decode=True, timeout_s=10)
        ss = r.split("\n")
        for s in ss:
            if "mCurrentFocus" not in s:
                continue
            if package_name in s:
                return True
        return False

    def start_app(self, package_name: str = None, activity_name: str = None):
        if package_name is None:
            package_name = conf.get_app_package()
        if activity_name is None:
            activity_name = conf.get_app_activity()
        self.device.shell("am start -n " + activity_name, decode=True, timeout_s=10)

    def stop_app(self, package_name: str = None):
        if package_name is None:
            package_name = conf.get_app_package()
        self.device.shell("am force-stop " + package_name, decode=True, timeout_s=10)

    def screen_capture(self) -> Optional[Image.Image]:
        try:
            result = self.device.shell("screencap -p", decode=False, timeout_s=10)
            if not result:
                log.error("截图失败：未获取到数据")
                return None
            img = Image.open(io.BytesIO(result))
            return img
        except (exceptions.AdbConnectionError, exceptions.AdbTimeoutError, ConnectionAbortedError, ConnectionRefusedError, ConnectionResetError, BrokenPipeError):
            log.error("adb device not found or timeout, reconnecting...")
            self.reconnect()
            return None
        except Exception as e:
            log.error(f"截图发生未知错误: {e}")
            return None

    def _touch_impl(self, pos: Tuple[int, int]):
        self.device.shell("input touchscreen tap {0} {1}".format(
            pos[0], pos[1]), decode=True, timeout_s=10)

    def _long_touch_impl(self, pos: Tuple[int, int], duration: int):
        self.device.shell("input swipe {0} {1} {2} {3} {4}".format(
            pos[0], pos[1],
            pos[0], pos[1], duration), decode=True, timeout_s=10)

    def _slide_impl(self, start_pos: Tuple[int, int], end_pos: Tuple[int, int], duration: int):
        self.device.shell("input swipe {0} {1} {2} {3} {4}".
                     format(start_pos[0], start_pos[1],
                            end_pos[0], end_pos[1], duration), decode=True, timeout_s=10)

    def base_target(self, pos):
        return pos[0], pos[1]

    def reconnect(self):
        self.stop_emulator()
        self.start_emulator()
        self.connect()

    def start_emulator(self):
        if platform.system().lower() == 'windows':
            if conf.get_emulator_path():
                os.startfile(conf.get_emulator_path())
                time.sleep(10)

    def stop_emulator(self):
        if platform.system().lower() == 'windows':
            if conf.get_emulator_path():
                subprocess.run('taskkill /f /im %s' % os.path.basename(conf.get_emulator_path()),
                               shell=True, text=True, timeout=10)
                time.sleep(3)
    
    def clean(self):
        if self.device and self.device.available:
            self.device.close()

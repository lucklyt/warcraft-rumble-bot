# cython: language_level=3
import time
from enum import Enum

from PIL import Image

from adaptor.android_adaptor import AndroidAdaptor
from conf import conf
from conf.conf import log
from flow.statistics_manager import StatisticsManager
from model import units
from utils import cv_utils


class RunningStatus(str, Enum):
    Running = "running"
    Stopped = "stopped"


class BotContext:
    def __init__(self):
        self.stats = StatisticsManager()
        self.source = None  # type: Image.Image
        self.screen_time = 0
        self.line_up_units = []
        self.adaptor = AndroidAdaptor() # 目前硬编码为 Android，未来可配置

        self.last_battle_time = time.time()
        self.enter_battle = False
        self.mode = ""
        self.start_time = time.time()
        self.slept = False
        self.expired_time = 180
        self.status = RunningStatus.Stopped

    def reset(self):
        self.stats.reset()
        self.source = None
        self.screen_time = 0
        # self.line_up_units = []  # 不要在这里清空配置信息

    def update_screen(self):
        self.screen_time = time.time()
        self.source = self.adaptor.screen_capture()
        if self.source is None:
            log.error("读取屏幕失败")
            return False
        cv_utils.clear_ocr_cache()
        return True

    def init_line_up_units(self):
        log.info("初始化顺序部署单位(1, 2, 3, 4)")
        self.line_up_units = units.anonymous_units

# 全局单例 Context
ctx = BotContext()

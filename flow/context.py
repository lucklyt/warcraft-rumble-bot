# cython: language_level=3
import time
from enum import Enum

from PIL import Image

from adaptor.android_adaptor import AndroidAdaptor
from conf import conf
from conf.conf import log
from flow.statistics_manager import StatisticsManager
from model import units
from model.units import Unit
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
        self.line_up_units = []
        if conf.get_anonymous_team():
            log.info("匿名战队")
            self.line_up_units = units.anonymous_units
            return
        us = conf.get_line_up()
        if len(us) == 0:
            raise Exception("line up config error")
        for u in us:
            name = u.get('name')
            talent = u.get('talent')
            if not name or not talent:
                log.fatal("line up config error")
                raise Exception("line up config error")
            unit = Unit.get_by_name(name)
            unit.equip_talent(talent)
            unit.priority = u.get('order', 0)
            if not Unit or not unit.valid():
                log.error("not support unit: %s-%s" % (name, talent))
                continue
            self.line_up_units.append(unit)
            log.info("line up unit: %s", name)
        Unit.get_by_name("狗头人矿工").equip_talent(conf.get_kobold_skin())

# 全局单例 Context
ctx = BotContext()

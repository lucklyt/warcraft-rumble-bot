# cython: language_level=3
import math
from enum import Enum

from PIL import Image

from conf.conf import log
from detect import image_cv

waiting_x = [-190, 10, 210, 410]
waiting_y = 1690


class PlacementState(Enum):
    NotWaiting = 0
    NotReady = 1
    Ready = 2


class Unit:
    """
    表示出牌区待部署卡牌槽位（1, 2, 3, 4）。
    采用顺序部署逻辑，通过识别灰色遮罩判断卡牌是否处于冷却/能量不足状态。
    """
    def __init__(self, name: str, priority: int = 0):
        self.name = name
        self.priority = priority

    def __eq__(self, other):
        return isinstance(other, Unit) and self.name == other.name

    def __hash__(self):
        return hash(self.name)

    def __str__(self):
        return f"Unit({self.name})"

    def placement_state(self, img: Image.Image, ec: int = 0):
        from flow.context import ctx
        targets = image_cv.detect_grey_blocks(img)
        pos = (waiting_x[int(self.name) - 1] + ctx.adaptor.base_width / 2, waiting_y)
        for t in targets:
            if math.dist(t, pos) < 100:
                return PlacementState.NotReady, pos
        return PlacementState.Ready, pos


anonymous_units = [Unit("1", priority=1),
                   Unit("2", priority=2),
                   Unit("3", priority=3),
                   Unit("4", priority=4)]

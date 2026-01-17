from abc import ABC, abstractmethod
from typing import Tuple, Optional
from PIL import Image
import random
import time
from conf import conf
from conf.conf import log

class DeviceAdaptor(ABC):
    def __init__(self):
        self.pos_deviation = conf.get_pos_deviation()
        self.touch_delay = conf.get_touch_delay()
        self.slide_duration = conf.get_slide_duration()

    @abstractmethod
    def connect(self):
        pass

    @abstractmethod
    def is_app_running(self, package_name: str) -> bool:
        pass

    @abstractmethod
    def start_app(self, package_name: str, activity_name: str = None):
        pass

    @abstractmethod
    def stop_app(self, package_name: str):
        pass

    @abstractmethod
    def screen_capture(self) -> Optional[Image.Image]:
        pass

    @abstractmethod
    def _touch_impl(self, pos: Tuple[int, int]):
        pass

    @abstractmethod
    def _long_touch_impl(self, pos: Tuple[int, int], duration: int):
        pass

    @abstractmethod
    def _slide_impl(self, start_pos: Tuple[int, int], end_pos: Tuple[int, int], duration: int):
        pass

    def random_pos(self, pos: Tuple[int, int]) -> Tuple[int, int]:
        x, y = pos
        if random.randint(0, 1):
            x = x + random.randint(0, self.pos_deviation)
        else:
            x = x - random.randint(0, self.pos_deviation)
        return x, y

    def touch(self, pos: Tuple[int, int]):
        rand_time = random.randint(0, self.touch_delay)
        _pos = self.random_pos(pos)
        log.debug("touch ({},{}), delay {}".format(_pos[0], _pos[1], rand_time))
        if rand_time < 10:
            self._touch_impl(_pos)
        else:
            self._long_touch_impl(_pos, rand_time)

    def slide(self, start_pos: Tuple[int, int], end_pos: Tuple[int, int], duration: int = None):
        _startPos = self.random_pos(start_pos)
        _stopPos = self.random_pos(end_pos)
        if duration is None:
            rand_time = random.randint(self.slide_duration[0], self.slide_duration[1])
        else:
            rand_time = duration
        self._slide_impl(_startPos, _stopPos, rand_time)

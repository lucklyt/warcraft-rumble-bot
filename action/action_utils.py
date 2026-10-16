# cython: language_level=3
import random
from typing import Optional

from PIL import Image

from conf import conf
from conf.conf import log
from flow.context import ctx
from utils import cv_utils


def find_pic_either_touch(source: Image.Image, *targets: Image.Image, accuracy: float = conf.get_cv_threshold()) -> bool:
    for target in targets:
        if find_pic_touch(source, target, accuracy):
            return True
    return False

# 寻找目标区块并在其范围内随机点击
def find_pic_touch(source: Image.Image, target: Image.Image, accuracy: float = conf.get_cv_threshold(),
                   max_t: bool = True, random_t: bool = False, ranged_t: int = -1) -> bool:
    pos = None
    if random_t or ranged_t >= 0:
        all_pos = cv_utils.find_pic_all_pos(source, target, return_center=True, accuracy=accuracy)
        log.debug("find_pic_touch all_pos: {}".format(all_pos))
        if all_pos and len(all_pos) > 0:
            if random_t:
                pos = random.choice(all_pos)
            elif ranged_t >= 0:
                pos = all_pos[ranged_t % len(all_pos)]
    elif max_t:
        pos = cv_utils.find_pic_max_pos(source, target, return_center=True, accuracy=accuracy)
    if pos is None:
        return False
    ctx.adaptor.touch(pos)
    return True

def find_text_touch(source: Image.Image, target: str, index: int = 0, rand: bool = True, y_min: Optional[int] = None, y_max: Optional[int] = None, exact: bool = False) -> bool:
    result = cv_utils.ocr_with_cache(source)
    if rand:
        random.shuffle(result)
    else:
        result.sort(key=lambda r: r.get("position")[0][0])
    log.debug("find_text_touch result: {}".format(result))
    rs = [r for r in result if (target == r.get("text", "").strip() if exact else target in r.get("text", "")) and (not y_min or y_min <= r.get("position")[0][1]) and
          (not y_max or r.get("position")[2][1] <= y_max)]
    if len(rs) == 0:
        log.debug("find_text_touch: no result for target {}".format(target))
        return False
    r = rs[index % len(rs)]
    pos = r.get('position')
    center = (pos[0][0] + pos[2][0]) / 2, (pos[0][1] + pos[2][1]) / 2
    # print(center)
    ctx.adaptor.touch(center)
    return True

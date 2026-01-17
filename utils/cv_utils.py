# cython: language_level=3
import os
import random
import time
from functools import lru_cache
from typing import Tuple, List, Optional, Union

import cv2
import dhash
import numpy
from PIL import Image
from cnocr import CnOcr

from conf import conf
from conf.conf import log


def delay(t: float):
    log.debug("【主动延时】延时 {0} 秒".format(t))
    time.sleep(t)

pos_deviation = conf.get_pos_deviation()

def random_pos(pos: Tuple[int, int]) -> Tuple[int, int]:
    x, y = pos
    if random.randint(0, 1):
        x = x + random.randint(0, pos_deviation)
    else:
        x = x - random.randint(0, pos_deviation)
    return x, y

# 截屏，识图，返回坐标
def find_pic_max_pos(source: Image.Image, target: Image.Image, return_center: bool = False, accuracy: float = conf.get_cv_threshold()) -> Optional[Tuple[int, int]]:
    left_top_pos = locate(source, target, accuracy)
    if left_top_pos is None:
        return None
    if return_center:
        return image_center(target, left_top_pos)
    else:
        return left_top_pos


def find_pic_all_pos(source: Image.Image, target: Image.Image, return_center: bool = False, accuracy: float = conf.get_cv_threshold()) -> List[Tuple[int, int]]:
    left_top_pos = locate_all(source, target, accuracy)
    if len(left_top_pos) == 0:
        return left_top_pos
    if return_center:
        return [image_center(target, pos) for pos in left_top_pos]
    else:
        return left_top_pos


def find_pics(source: Image.Image, *targets: Image.Image, return_center: bool = False, accuracy: float = conf.get_cv_threshold()) -> Optional[Tuple[int, int]]:
    for target in targets:
        pos = find_pic_max_pos(source, target, return_center, accuracy)
        if pos:
            return pos
    return None


ocr = CnOcr(rec_model_name="doc-densenet_lite_136-gru", det_model_name="ch_PP-OCRv3_det",
            rec_model_fp=os.path.join(conf.ocr_path, "doc-densenet_lite_136-v2.3.onnx"))
number_ocr = CnOcr(rec_model_name="number-densenet_lite_136-gru", det_model_name="ch_PP-OCRv3_det",
                   rec_model_fp=os.path.join(conf.ocr_path, "number-densenet_lite_136-v2.3.onnx"))


def find_text_all(source: Image.Image, *targets: str) -> bool:
    result = ocr_with_cache(source)
    for target in targets:
        found = False
        for r in result:
            if target in r.get("text", ""):
                found = True
                break
        if not found:
            return False
    return True


def find_text_either(source: Image.Image, *targets: str, y_min: Optional[int] = None, y_max: Optional[int] = None) -> bool:
    result = ocr_with_cache(source)
    for target in targets:
        rs = [r for r in result if target in r.get("text", "") and (not y_min or y_min <= r.get("position")[0][1]) and
              (not y_max or r.get("position")[2][1] <= y_max)]
        if len(rs) > 0:
            return True
    return False


def get_texts(source: Image.Image, sort_pos: bool = False, merge: bool = False) -> Union[List[str], str]:
    result = ocr_with_cache(source)
    if sort_pos:
        result = sorted(result, key=lambda x: x.get('position')[0][0])
    if merge:
        return "".join([r.get('text') for r in result])
    return [r.get('text') for r in result]


def recognize_number(source: Image.Image) -> int:
    result = number_ocr.ocr(source)
    log.debug("number_ocr result: {}".format(result))
    for r in result:
        return int(r.get('text'))
    return 0


# 从source图片中查找wanted图片所在的位置，当置信度大于accuracy时返回找到的最大置信度位置的左上角坐标
def locate(source: Image.Image, wanted: Image.Image, accuracy: float = 0.90) -> Optional[Tuple[int, int]]:
    screen_cv2 = cv2.cvtColor(numpy.array(source), cv2.COLOR_RGB2BGR)
    wanted_cv2 = cv2.cvtColor(numpy.array(wanted), cv2.COLOR_RGB2BGR)

    result = cv2.matchTemplate(screen_cv2, wanted_cv2, cv2.TM_CCOEFF_NORMED)
    min_val, max_val, min_loc, max_loc = cv2.minMaxLoc(result)
    log.debug("locate: {},{},{},{}".format(min_val, max_val, min_loc, max_loc))

    if max_val >= accuracy:
        return max_loc
    else:
        return None


def locate_all(source: Image.Image, wanted: Image.Image, accuracy: float = 0.90) -> List[Tuple[int, int]]:
    loc_pos = []
    screen_cv2 = cv2.cvtColor(numpy.array(source), cv2.COLOR_RGB2BGR)
    wanted_cv2 = cv2.cvtColor(numpy.array(wanted), cv2.COLOR_RGB2BGR)

    result = cv2.matchTemplate(screen_cv2, wanted_cv2, cv2.TM_CCOEFF_NORMED)
    location = numpy.where(result >= accuracy)

    ex, ey = 0, 0
    for pt in zip(*location[::-1]):
        x = pt[0]
        y = pt[1]

        if (x - ex) + (y - ey) < 15:  # 去掉邻近重复的点
            continue
        ex, ey = x, y

        loc_pos.append([int(x), int(y)])

    return loc_pos


# 给定目标尺寸大小和目标左上角顶点坐标，即可给出目标中心的坐标
def image_center(img: Image.Image, top_left_pos: Tuple[int, int]) -> Optional[Tuple[int, int]]:
    tlx, tly = top_left_pos
    if tlx < 0 or tly < 0 or img.width <= 0 or img.height <= 0:
        return None
    return tlx + img.width / 2, tly + img.height / 2


def save_image(img: Image.Image, filename: str):
    path = os.path.join(conf.cache_dir, filename + ".png")
    img.save(path)


def delete_expired_files():
    for f in os.listdir(conf.cache_dir):
        file_path = os.path.join(conf.cache_dir, f)
        if os.stat(file_path).st_mtime < time.time() - 3600:
            if os.path.isfile(file_path):
                os.remove(file_path)


def crop_image(img: Image.Image, left_top_pos: Tuple[int, int], right_bottom_pos: Tuple[int, int]) -> Image.Image:
    tlx, tly = left_top_pos
    rbx, rby = right_bottom_pos
    return img.crop((tlx, tly, rbx, rby))


class ImageHash:
    def __init__(self, image: Image.Image):
        self.image = image

    def __hash__(self):
        return dhash.dhash_int(self.image)

    def __eq__(self, other):
        return self.__hash__() == other.__hash__()


def ocr_with_cache(image):
    return ocr_with_hash(ImageHash(image))


@lru_cache(maxsize=1)
def ocr_with_hash(image: ImageHash):
    result = ocr.ocr(image.image)
    log.debug("get_texts result: {}".format(result))
    return result


def clear_ocr_cache():
    ocr_with_hash.cache_clear()

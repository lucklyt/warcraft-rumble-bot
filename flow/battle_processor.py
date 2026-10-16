# cython: language_level=3
import math
import random
import time

from PIL import Image

import detect.image_cv
from conf import conf, constants
from conf.conf import log
from detect import energy
from flow.context import ctx
from flow.game_processor import processor
from model import units
from model.units import Unit, PlacementState
from utils import cv_utils

placement_pos_list = []
base_defense_y = constants.BASE_DEFENSE_Y


def init_placement_pos(mode="pve"):
    global placement_pos_list
    # 默认部署位置为基地左右
    placement_pos_list = []
    for x_offset, y_offset in constants.PLACEMENT_POS_OFFSETS:
        placement_pos_list.append((constants.CENTER_X + x_offset, base_defense_y + y_offset))
    if ctx.stats.continues_failed >= 3:
        for _ in range(int(ctx.stats.continues_failed / 3)):
            placement_pos_list = move_to_end(placement_pos_list, placement_pos_list[0])


placement_order = []
cur_placement_index = 0
last_placement_pos = None
last_pos_count = 0
last_placement_unit = None


def reset_placement_order(mode="pve"):
    global placement_order, cur_placement_index, last_placement_pos, last_pos_count, last_placement_unit
    cur_placement_index = 0
    last_placement_pos = None
    last_pos_count = 0
    last_placement_unit = None
    # 按照 1, 2, 3, 4 顺序部署
    placement_order = [[u] for u in ctx.line_up_units]
    init_placement_pos(mode)
    log.debug("初始化顺序部署顺序: %s", placement_order_str(placement_order))
    log.debug("初始化兜底部署位置: %s", placement_pos_list)


def placement_order_str(orders):
    return "  ->  ".join(",".join(u.name for u in us) for us in orders)


def move_to_end(lst, elem):
    lst = [x for x in lst if x != elem] + [elem]
    return lst


def valid_play_pos(pos):
    if ctx.adaptor.base_width / 2 - constants.VALID_PLAY_X_OFFSET < pos[0] < ctx.adaptor.base_width / 2 + constants.VALID_PLAY_X_OFFSET and pos[1] < constants.VALID_PLAY_Y_TOP:
        return False
    if pos[1] > constants.VALID_PLAY_Y_BOTTOM:
        return False
    return True


enemy_pos_map = dict()


def get_enemy_pos():
    targets = detect.image_cv.detect_enemy_tag(ctx.source)
    sorted_targets = sorted(targets, key=lambda pos: math.dist(pos, (ctx.adaptor.base_width / 2, base_defense_y)))
    for target in sorted_targets:
        enemy_pos_map[target] = enemy_pos_map.get(target, 0) + 1
        if valid_play_pos(target) and enemy_pos_map[target] < 8:
            log.debug("发现em可能位置 {}".format(ctx.adaptor.base_target(target)))
            return target
    return None


def get_defensive_pos():
    targets = detect.image_cv.detect_defensive_structure(ctx.source)
    targets = [target for target in targets if valid_play_pos(target)]
    targets.sort(key=lambda pos: pos[1])
    if len(targets) > 0:
        log.debug("检测ds位置 {}".format([ctx.adaptor.base_target(target) for target in targets]))
    result = []
    for target in targets:
        if target[0] - 150 > 0:
            result.append((target[0] - 150, target[1]))
        if target[0] + 150 < ctx.adaptor.base_width:
            result.append((target[0] + 150, target[1]))
    return result


def get_placement_pos(unit: Unit):
    global placement_pos_list, cur_placement_index, last_placement_pos, last_pos_count
    enemy_pos = get_enemy_pos()
    defensive_pos = get_defensive_pos() + placement_pos_list
    if enemy_pos:
        if len(defensive_pos) == 0:
            last_placement_pos = enemy_pos
            return last_placement_pos

        poses = [pos for pos in defensive_pos if pos[1] > enemy_pos[1]]
        if len(poses) == 0:
            poses = defensive_pos

        last_placement_pos = min(poses, key=lambda pos: math.dist(pos, enemy_pos))
        return last_placement_pos

    defensive_pos = defensive_pos[:3]
    return defensive_pos[0]


def placement_unit():
    global placement_pos_list, cur_placement_index, last_placement_unit
    if not ctx.update_screen() or ctx.source is None:
        return -1
    start_time = time.time()
    state = PlacementState.NotWaiting
    waiting_unit = []
    ec = energy.recognize(ctx.source)
    if ec <= 0:
        return -1
    log.debug("当前能量值 {}, 延迟 {:.1f}s".format(ec, time.time() - ctx.screen_time))
    if processor.should_failed():
        log.debug("连胜次数已满，不再放置单位")
        return 1

    cur_placement_order = (placement_order[cur_placement_index % len(placement_order):] +
                           placement_order[:cur_placement_index % len(placement_order)])
    for k in range(len(cur_placement_order)):
        cur_placement_order[k] = (cur_placement_order[k][cur_placement_index % len(cur_placement_order[k]):] +
                                  cur_placement_order[k][:cur_placement_index % len(cur_placement_order[k])])
    log.debug(
        "当前放置顺序 {}，延迟 {:.1f}s".format(placement_order_str(cur_placement_order),
                                              time.time() - ctx.screen_time))

    for us in cur_placement_order:
        for u in us:
            state, pos = u.placement_state(ctx.source, ec)
            if state == PlacementState.Ready:
                target_pos = get_placement_pos(u)
                log.debug("单位 %s 能量已满，部署位置：%s->%s", u.name, ctx.adaptor.base_target(pos),
                         ctx.adaptor.base_target(target_pos))
                cur_placement_index = cur_placement_index + 1
                last_placement_unit = u
                ctx.adaptor.slide(pos, target_pos)
                break
            elif state == PlacementState.NotReady:
                waiting_unit.append(u.name)
                break
        if state == PlacementState.Ready:
            break
        if len(waiting_unit) > 0:
            log.debug("当前能量值[{}],单位[{}]能量未满，继续等待".format(ec, waiting_unit))
            break

    if state == PlacementState.NotWaiting and len(waiting_unit) == 0:
        if ec > 3:
            log.error("当前能量值[{}],错误没有找到任何单位！！".format(ec))
            processor.save_err_source()
            if ec >= 7:
                random_placement()
    log.debug("当前能量值[{}],部署单位处理完成，耗时 {:.2f}s".format(ec, time.time() - start_time))
    cv_utils.delay(0.5)
    return int(state == PlacementState.Ready) + len(waiting_unit)


def random_placement():
    cards_pos = [(ctx.adaptor.base_width / 2 + units.waiting_x[0], constants.RANDOM_PLACEMENT_CARD_Y),
                 (ctx.adaptor.base_width / 2 + units.waiting_x[1], constants.RANDOM_PLACEMENT_CARD_Y),
                 (ctx.adaptor.base_width / 2 + units.waiting_x[2], constants.RANDOM_PLACEMENT_CARD_Y),
                 (ctx.adaptor.base_width / 2 + units.waiting_x[3], constants.RANDOM_PLACEMENT_CARD_Y)]
    random.shuffle(cards_pos)
    for card in cards_pos:
        ctx.adaptor.slide(card, placement_pos_list[random.randrange(0, len(placement_pos_list))])


def map_init(mode):
    ctx.init_line_up_units()

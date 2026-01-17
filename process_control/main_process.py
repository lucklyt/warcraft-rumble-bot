# cython: language_level=3
import sys
import time
import traceback
from enum import Enum

from conf import conf
from conf.conf import log
from emulator import script_helper as gamer
from process_control import battle_processor as battle
from process_control.context import ctx
from process_control.game_processor import processor

last_battle_time = time.time()
enter_battle = False
mode = ""
start_time = time.time()
slept = False
expired_time = 180


class RunningStatus(str, Enum):
    Running = "running"
    Stopped = "stopped"


status = RunningStatus.Stopped


def prepare():
    try:
        global enter_battle
        global last_battle_time
        global mode
        enter_battle = False
        while True:
            log.debug("准备阶段判断开始")
            if status == RunningStatus.Stopped:
                return
            if time.time() - last_battle_time > 60:
                if processor.something_wrong():
                    return
            if time.time() - last_battle_time > expired_time:
                log.error("异常！长时间没进入战斗界面")
                restart_game()
            if not ctx.update_screen():
                break
            if conf.game_mode() == "winter":
                if processor.match_task():
                    continue
                if processor.start_winter_task():
                    continue
                if processor.select_winter_task():
                    continue
                if processor.switch_to_winter_task():
                    continue
            if processor.is_main_title():
                log.debug("在主界面")
                if processor.check_network():
                    continue
                if processor.remove_support_icon():
                    continue
                if conf.game_mode() != "pvp":
                    if processor.click_arclight_map():
                        continue
                    if processor.goto_arclight_map():
                        continue
                    if processor.click_task_award():
                        continue
                    if processor.open_task_interface():
                        continue
                if conf.game_mode() != "pve":
                    if processor.open_pvp_interface():
                        continue
            elif processor.arclight_take_award():
                continue
            elif processor.start_arclight_task():
                enter_battle = True
                mode = "arclight"
                break
            elif processor.select_arclight_task():
                continue
            elif processor.arclight_back():
                continue
            elif processor.do_select_task():
                enter_battle = True
                mode = "pve"
                break
            elif processor.do_take_exp_award():
                continue
            elif conf.game_mode() != "pve" and processor.start_pvp_match():
                enter_battle = True
                mode = "pvp"
                break
            else:
                break
        log.debug("准备阶段结束")

    except KeyboardInterrupt:
        sys.exit()
    except Exception as e:
        processor.save_err_source()
        log.error(traceback.format_exc())


def battle_flow():
    global last_battle_time
    global enter_battle
    global mode
    started = False
    start_count = 0
    try:
        log.debug("战斗阶段判断")
        st = time.time()
        battle.map_init(mode)
        battle.reset_placement_order(mode)
        while True:
            if status == RunningStatus.Stopped:
                return
            if time.time() - st > 360:
                log.error("异常!战斗中停留时间过长,重启游戏")
                restart_game()
                return
            if start_count > 10:
                log.error("点击开始10次仍无反应，估计卡死了重启游戏")
                restart_game()
                return
            if not ctx.update_screen():
                log.error("获取图片失败")
                break
            if not started or time.time() - last_battle_time > 3:
                if processor.session_error():
                    break
                if processor.continue_battle():
                    gamer.delay(0.2)
                    continue
                if processor.is_battle_over():
                    if enter_battle and time.time() - st < 30:
                        log.debug("战斗中不识别画面，等待时间不够，继续等待")
                    else:
                        log.debug("战斗结束退出")
                        break
            if not started:
                if processor.is_loading():
                    log.debug("加载中")
                    gamer.delay(0.1)
                    continue
                if processor.is_cut_scenes():
                    log.debug("战斗动画播放中")
                    gamer.delay(0.1)
                    continue
            if not started or time.time() - last_battle_time > 5:
                log.debug("not started and > 5s  since last battle")
                if processor.start_battle():
                    ctx.update_screen()
                    start_count = start_count + 1
            if battle.placement_unit() >= 0:
                log.debug("placement return >= 0")
                started = True
                last_battle_time = time.time()

        log.debug("战斗阶段结束")
    except KeyboardInterrupt:
        sys.exit()
    except Exception as e:
        log.error(traceback.format_exc())
        processor.save_err_source()


def settlement():
    try:
        got = False
        log.debug("结算阶段判断")
        while True:
            if status == RunningStatus.Stopped:
                return
            if not ctx.update_screen():
                break
            if time.time() - last_battle_time > expired_time:
                log.error("异常！长时间没进入战斗界面")
                restart_game()
                return
            if processor.is_settlement_interface():
                log.debug("在结算页面")
                if not got:
                    processor.battle_statistical()
                    got = True
                if processor.return_main_interface():
                    if not ctx.update_screen():
                        break
                    if processor.do_take_exp_award():
                        break
            else:
                break
    except KeyboardInterrupt:
        sys.exit()
    except Exception as e:
        log.error(traceback.format_exc())


def check_other():
    try:
        global last_battle_time, slept
        log.debug("检查其他")
        if status == RunningStatus.Stopped:
            return
        if processor.do_take_exp_award():
            return
        if conf.get_auto_delete_cache():
            gamer.delete_expired_files()
        if  ctx.stats.total != 0 and ctx.stats.total % 1000 == 0:
            log.info("休息半小时")
            processor.close_game()
            st = time.time()
            while True:
                if status == RunningStatus.Stopped:
                    return
                if time.time() - st > 1800:
                    restart_game()
                    return
                time.sleep(1)
        if time.time() - last_battle_time < 30:
            return
        if time.time() - last_battle_time > expired_time:
            log.error("异常！长时间没进入战斗界面")
            restart_game()
        if not ctx.update_screen():
            return
        if processor.check_network():
            return
        if processor.do_take_exp_award():
            return
        if processor.take_unit_award():
            return
        elif processor.do_error_conform():
            return
        elif processor.do_user_level_up():
            return
        elif processor.unit_level_up():
            return
        elif not processor.is_game_open():
            processor.open_game()
        elif processor.take_lost_thing():
            log.info("未领取的物品!")
        elif processor.choose_exp():
            return
        elif processor.wait_server():
            return
        elif processor.rank_up():
            log.info("排名提升")
        elif processor.leave_h5():
            return
        elif processor.cancel_exit_game():
            return

    except KeyboardInterrupt:
        sys.exit()
    except Exception as e:
        processor.save_err_source()
        log.error(traceback.format_exc())


def restart_game():
    global last_battle_time
    processor.close_game()
    processor.open_game()
    last_battle_time = time.time()


def init():
    global last_battle_time, start_time, mode, slept
    last_battle_time = time.time()
    start_time = time.time()
    mode = ""
    slept = False
    try:
        processor.init()
        if not processor.is_game_open():
            processor.open_game()
    except Exception as e:
        log.error(traceback.format_exc())


def run():
    init()
    global status
    status = RunningStatus.Running
    while True:
        if status == RunningStatus.Stopped:
            log.debug("已停止退出")
            break
        if not conf.schedule_check():
            log.info("不在定时区间，结束")
            break
        prepare()
        battle_flow()
        settlement()
        check_other()
    processor.clean()


def stop():
    global status
    status = RunningStatus.Stopped


if __name__ == "__main__":
    run()

# cython: language_level=3
import datetime as dt
import time
from datetime import datetime

import pytz
from PIL import Image

import conf.conf as conf
from conf.conf import log
from conf import constants
from emulator import adb_helper, units, game_state, game_actions
from emulator import script_helper as gamer
from emulator.units import Unit

source = Image.Image()
screen_time = time.time()

# 统计数据
victory = 0
failed = 0
draw = 0
total = 0
got_exp = 0
start = time.time()
continues_failed = 0
continues_victory = 0
exp_0_cnt = 0
last_battle_result = ""
unit_got_exp = dict()

# 状态变量
line_up_units = []
task_select_index = 0

def capture():
    global source, screen_time
    source = None
    screen_time = time.time()
    source = gamer.screen_picture()
    if source is None:
        log.error("ADB读取屏幕失败")
        return False
    gamer.clear_ocr_cache()
    return True

def save_err_source():
    try:
        if source is not None and source.width != 0 and source.height != 0:
            file_name = "err_" + datetime.now().strftime(conf.get_capture_file_name())
            gamer.save_image(source, file_name)
            return file_name
        return "no_source"
    except Exception as e:
        pass

def init_line_up_units():
    global line_up_units
    line_up_units = []
    if conf.get_anonymous_team():
        log.info("匿名战队")
        line_up_units = units.anonymous_units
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
        line_up_units.append(unit)
        log.info("line up unit: %s", name)
    Unit.get_by_name("狗头人矿工").equip_talent(conf.get_kobold_skin())

def get_task_index():
    global task_select_index
    if conf.get_anonymous_team():
        task_select_index += 1
        return task_select_index
    
    tasks = game_actions.get_task_options(source)
    log.info("任务列表候选单位为 {}".format(tasks))
    
    if last_battle_result == "victory" or last_battle_result == "":
        for i in range(len(tasks)):
            for j in line_up_units:
                log.debug("任务选择检测:{} {}".format(j.name, tasks[i]))
                if j.name.find(tasks[i]) >= 0 or j.name.replace("·", "").find(tasks[i]) >= 0:
                    task_select_index = i
                    log.info("上场战斗胜利，优先选择战队成员任务:{}(序号{})".format(j.name, task_select_index))
                    return task_select_index
        log.error("任务选择检测战队成员任务失败，确认出场配置正确")
    
    task_select_index += 1
    if len(tasks) == 0:
        tasks = ["任务列表识别错误"]
    log.info("上场战斗失败或者其他情况，选择下一任务:{}(序号{})".format(
        tasks[task_select_index % len(tasks)], task_select_index))
    return task_select_index

def do_select_task():
    if not game_state.has_task_start(source):
        return False
    return game_actions.click_task_start(source, get_task_index())

def do_take_exp_award():
    global got_exp, unit_got_exp, exp_0_cnt
    if not game_state.has_task_claim(source):
        return False
    
    if not game_actions.click_task_claim(source):
        return False

    exp = game_actions.recognize_exp_reward(source)
    if exp == 0:
        exp_0_cnt += 1
    else:
        exp_0_cnt = 0
    got_exp = got_exp + exp
    
    name = game_actions.recognize_exp_unit_name(source)
    unit_got_exp[name] = unit_got_exp.get(name, 0) + exp
    
    log.info(
        "领取奖励,已获取经验值 {}({}+{})exp, 经验获取速率 {:.2f}exp/s".format(got_exp, name, exp, got_exp / (
                time.time() - start)))
    log.info("各单位领取经验分布为 {}".format(unit_got_exp))

    return True

def do_error_conform():
    if game_state.has_error_confirm(source):
        log.error("监测到错误弹框")
        return game_actions.click_error_confirm(source)
    return False

def unit_level_up():
    if game_state.has_level_up(source):
        log.info("单位等级提升")
        gamer.delay(6)
        return True
    return False

def do_user_level_up():
    if game_state.has_user_level_up(source):
        log.info("收藏等级提升，领取奖励")
        return game_actions.click_user_level_up_claim(source)
    return False

def open_task_interface():
    return game_actions.click_task_tab(source)

def open_pvp_interface():
    return game_actions.click_pvp_button(source)

def start_pvp_match():
    return game_actions.click_pvp_match(source)

def is_loading():
    log.debug("is_loading")
    if game_actions.click_skip_loading(source):
        return True
    return game_state.is_loading(source)

def is_cut_scenes():
    log.debug("is_cut_scenes")
    if game_actions.click_skip_cutscene(source):
        return True
    return game_state.is_cut_scenes(source)

def continue_battle():
    log.debug("continue_battle judge")
    return game_actions.click_continue_battle(source)

def start_battle():
    return game_actions.click_battle_start(source)

def return_main_interface():
    return game_actions.click_return_main(source)

def take_lost_thing():
    if game_state.has_lost_thing(source):
        log.info("发现未领取的物品")
        return game_actions.click_take_lost_thing(source)
    log.debug("没有未领取的物品")
    return False

def take_unit_award():
    if game_state.has_unit_award(source):
        return game_actions.click_unit_award_select()
    return False

def rank_up():
    return game_state.has_rank_up(source)

def should_failed():
    return continues_victory >= constants.CONTINUES_VICTORY_THRESHOLD and conf.game_mode() == "pve"

def battle_statistical():
    global victory, failed, draw, total, got_exp, last_battle_result, continues_failed, continues_victory, exp_0_cnt
    if should_failed():
        continues_victory = 0
        return
    total = total + 1
    
    # 判断胜负
    if gamer.find_text_either(source, "胜", "利"):
        victory += 1
        last_battle_result = "victory"
        continues_failed = 0
        continues_victory += 1
    elif gamer.find_text_either(source, "失", "败"):
        failed = failed + 1
        last_battle_result = "failed"
        continues_failed += 1
        continues_victory = 0
    elif gamer.find_text_either(source, "平", "局"):
        draw = draw + 1
        last_battle_result = "draw"
        continues_failed += 1
        continues_victory = 0
    else:
        save_err_source()
        victory += 1
        last_battle_result = "unknown"
        continues_victory = 0
        log.error("结算页面无法识别结果 %s", save_err_source())
    
    exp = game_actions.recognize_settlement_exp(source)
    if exp == 0:
        exp_0_cnt += 1
    else:
        exp_0_cnt = 0
    got_exp = got_exp + exp
    
    detail_info = "结算，已运行时间 %s, 总场次 %d,总获取经验值 %d(+%d), 胜利 %d(连胜%d), 失败 %d, 平局 %d, 胜率 %.2f, 单局平均时长 %d秒" % (
        dt.timedelta(seconds=time.time() - start - int((total - 1) / 40) * 1800), total, got_exp, exp, victory,
        continues_victory,
        failed, draw, victory / total, (time.time() - start - int((total - 1) / 40) * 1800) / total)
    log.info(detail_info)

def start_arclight_task():
    if total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
        return False
    return game_actions.click_arclight_start(source)

def select_arclight_task():
    if total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
        return False
    return game_actions.click_arclight_task_list(source)

def click_arclight_map():
    if total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
        return False
    return game_actions.click_arclight_map(source)

def goto_arclight_map():
    if total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
        return False
    return game_actions.click_arclight_intros(source)

def click_task_award():
    return game_actions.click_main_task_award(source)

def arclight_take_award():
    if total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
        return False
    return game_actions.click_arclight_take_award(source)

def arclight_back():
    return game_actions.click_arclight_back(source)

def remove_support_icon():
    return game_actions.click_support_icon(source)

def cancel_exit_game():
    if game_state.has_exit_game_dialog(source):
        return game_actions.click_cancel_exit(source)
    return False

def check_network():
    if game_state.has_network_error(source):
        log.error("网络异常提示")
        return game_actions.click_network_retry(source)
    return False

def something_wrong():
    if game_state.has_google_play_error(source):
        log.error("Google Play 服务异常")
        game_actions.close_game()
        adb_helper.start_play_game()
        gamer.delay(3)
        game_actions.open_game()
        return game_actions.click_google_play_retry(source)
    return False

def leave_h5():
    return game_actions.click_h5_done(source)

def session_error():
    if game_state.has_session_error(source):
        log.error("会话错误")
        return game_actions.click_session_error_confirm(source)
    return False

def choose_exp():
    if game_state.has_exp_choose(source):
        return game_actions.click_exp_choose_left()
    return False

def wait_server():
    if game_state.has_server_wait(source):
        log.error("等待服务器报错，点击重载游戏")
        gamer.delay(2)
        return True
    return False

def init():
    init_line_up_units()
    global victory, failed, draw, total, got_exp, last_battle_result, continues_failed, \
        continues_victory, start, unit_got_exp
    victory = 0
    failed = 0
    draw = 0
    total = 0
    got_exp = 0
    start = time.time()
    continues_failed = 0
    continues_victory = 0
    last_battle_result = ""
    unit_got_exp = dict()
    adb_helper.init()

def clean():
    adb_helper.clean()

def switch_to_winter_task():
    if game_state.has_winter_task_tab(source):
        return game_actions.click_winter_task_tab(source)
    return False

def select_winter_task():
    if game_state.has_winter_task_normal(source):
        game_actions.slide_winter_task()
        capture()
        return game_actions.click_winter_task_heroic(source)
    return False

def start_winter_task():
    if game_state.has_winter_task_start(source):
        return game_actions.click_arclight_start(source)
    return False

def match_task():
    if game_state.has_match_queue(source):
        return game_actions.click_match_queue(source)
    return False

# 代理 game_state 的函数，保持接口兼容
def is_main_title():
    return game_state.is_main_title(source)

def is_fish_time(img):
    return game_state.is_fish_time(img)

def is_battle_over():
    return game_state.is_battle_over(source)

def is_settlement_interface():
    return game_state.is_settlement_interface(source)

def is_game_open():
    return adb_helper.is_app_running()

def open_game():
    return game_actions.open_game()

def close_game():
    return game_actions.close_game()

# cython: language_level=3
import re

from PIL import Image

from action import action_utils
from conf import constants
from conf.conf import log
from detect import game_state
from flow.context import ctx
from utils import cv_utils


# -----------------------------------------------------------------------------
# 基础操作
# -----------------------------------------------------------------------------

def open_game():
    log.info("打开游戏")
    ctx.adaptor.start_app()
    cv_utils.delay(20)
    if not ctx.adaptor.is_app_running():
        log.error("启动游戏失败,关闭模拟器")
        if hasattr(ctx.adaptor, 'stop_emulator'):
            ctx.adaptor.stop_emulator()
        return False
    return True

def close_game():
    log.info("关闭游戏")
    ctx.adaptor.stop_app()
    cv_utils.delay(1)

def restart_game():
    close_game()
    open_game()

# -----------------------------------------------------------------------------
# 界面导航与交互
# -----------------------------------------------------------------------------

def click_task_start(source: Image.Image, index: int = 0):
    if action_utils.find_text_touch(source, "开始", index=index, rand=False):
        log.debug("开始任务")
        cv_utils.delay(3)
        return True
    return False

def click_task_claim(source: Image.Image):
    y_min, y_max = constants.TASK_CLAIM_Y_RANGE
    return action_utils.find_text_touch(source, "领取", y_min=y_min, y_max=y_max)

def click_pvp_button(source: Image.Image):
    y_min, y_max = constants.PVP_BUTTON_Y_RANGE
    if action_utils.find_text_touch(source, "竞技", y_min=y_min, y_max=y_max):
        log.debug("打开竞技")
        cv_utils.delay(0.5)
        return True
    return False

def click_pvp_match(source: Image.Image):
    if action_utils.find_text_touch(source, "乱斗"):
        log.debug("开始匹配对手")
        cv_utils.delay(15)
        return True
    return False

def click_battle_start(source: Image.Image):
    if action_utils.find_text_touch(source, "开始"):
        log.debug("进入战斗画面：点击开始")
        cv_utils.delay(0.5)
        return True
    return False

def click_return_main(source: Image.Image):
    if action_utils.find_text_touch(source, "继续"):
        log.debug("点击继续")
        cv_utils.delay(4)
        return True
    if action_utils.find_text_touch(source, "世界地图"):
        log.debug("点击世界地图")
        cv_utils.delay(4)
        return True
    return False

def click_take_lost_thing(source: Image.Image):
    if action_utils.find_pic_touch(source, game_state.image_take_lost_button):
        log.info("点击领取")
        cv_utils.delay(1)
        return True
    return False

def click_unit_award_select():
    log.info("选择单位奖励")
    ctx.adaptor.touch(constants.UNIT_REWARD_SELECT_POS)
    return True

def click_exp_choose_left():
    log.info("领取左边单位的经验值")
    ctx.adaptor.touch(constants.EXP_CHOOSE_LEFT_POS)
    cv_utils.delay(2)

def click_skip_loading(source: Image.Image):
    if action_utils.find_text_touch(source, "点击跳"):
        log.debug("点击跳过")
        return True
    return False

def click_skip_cutscene(source: Image.Image):
    if action_utils.find_text_touch(source, "点击跳过"):
        log.debug("点击跳过")
        return True
    return False

def click_continue_battle(source: Image.Image):
    if action_utils.find_pic_touch(source, game_state.battle_continue_img):
        log.info("游戏暂停了，继续")
        return True
    return False

def click_error_confirm(source: Image.Image):
    if action_utils.find_text_touch(source, "确定"):
        cv_utils.delay(30)
        return True
    return False

def click_network_retry(source: Image.Image):
    if action_utils.find_text_touch(source, "重试"):
        log.info("点击重试")
        cv_utils.delay(2)
        return True
    return False

def click_google_play_retry(source: Image.Image):
    if action_utils.find_text_touch(source, "重试"):
        log.info("点击重试")
        cv_utils.delay(2)
        return True
    return False

def click_session_error_confirm(source: Image.Image):
    if action_utils.find_text_touch(source, "确定"):
        log.info("点击确定")
        cv_utils.delay(10)
        return True
    return False

def click_user_level_up_claim(source: Image.Image):
    if action_utils.find_text_touch(source, "领取奖励"):
        log.info("领取奖励成功")
        cv_utils.delay(5)
        return True
    return False

def click_support_icon(source: Image.Image):
    if action_utils.find_pic_touch(source, game_state.img_support):
        log.info("点击支持图标")
        cv_utils.delay(3)
        return True
    return False

def click_cancel_exit(source: Image.Image):
    if action_utils.find_text_touch(source, "取消"):
        log.info("返回游戏")
        return True
    return False

def click_h5_done(source: Image.Image):
    area = constants.H5_CLOSE_CHECK_AREA
    img = cv_utils.crop_image(source, (area[0], area[1]), (area[2], area[3]))
    if action_utils.find_text_touch(img, "Done"):
        log.info("关闭H5页面")
        return True
    return False

def click_task_tab(source: Image.Image):
    if action_utils.find_text_touch(source, "任务"):
        log.debug("打开任务面板")
        cv_utils.delay(0.5)
        return True
    return False

def click_winter_task_tab(source: Image.Image):
    if action_utils.find_text_touch(source, "任务"):
        log.debug("切换到冬幕节任务标签页面")
        cv_utils.delay(0.5)
        return True
    return False

def slide_winter_task():
    ctx.adaptor.slide(constants.WINTER_TASK_SLIDE[0], constants.WINTER_TASK_SLIDE[1])
    cv_utils.delay(0.3)

def click_winter_task_heroic(source: Image.Image):
    if action_utils.find_text_touch(source, "英雄难度合作"):
        log.debug("选择冬幕节任务")
        cv_utils.delay(0.5)
        return True
    return False

def click_arthas_task_normal(source: Image.Image):
    if action_utils.find_text_touch(source, "普通难度合作"):
        log.debug("选择普通合作任务")
        cv_utils.delay(0.5)
        return True
    return False

def click_halloween_tag(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_halloween_tag, accuracy=0.82):
        log.info("点击万圣节主界面南瓜图标")
        cv_utils.delay(2.5)
        return True
    return False

def click_halloween_entry(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_halloween_entry, accuracy=0.75):
        log.info("点击万圣节地图入口南瓜头")
        cv_utils.delay(1.5)
        return True
    return False

def pan_to_halloween_entry():
    log.info("主界面未发现万圣节入口，滑动地图寻找万圣节入口")
    ctx.adaptor.slide(constants.HALLOWEEN_MAP_PAN_SLIDE[0], constants.HALLOWEEN_MAP_PAN_SLIDE[1], duration=400)
    cv_utils.delay(1.5)
    return True


def click_halloween_task_tab(source: Image.Image):
    y_min = int(source.height * 0.25)
    y_max = int(source.height * 0.45)
    if action_utils.find_text_touch(source, "任务", y_min=y_min, y_max=y_max):
        log.info("切换到万圣节任务标签页面")
        cv_utils.delay(1.0)
        return True
    return False

def slide_halloween_task():
    ctx.adaptor.slide(constants.HALLOWEEN_TASK_SLIDE[0], constants.HALLOWEEN_TASK_SLIDE[1])
    cv_utils.delay(0.8)

def click_halloween_task_coop_normal(source: Image.Image):
    if action_utils.find_text_touch(source, "普通难度合作", rand=False, exact=True):
        log.info("选择万圣节普通难度合作任务")
        cv_utils.delay(1.5)
        return True
    return False

def click_halloween_start(source: Image.Image):
    # 关卡名在普通和英雄难度相同，必须检查难度后才能开始。
    if cv_utils.find_text_either(source, "英雄难度合作"):
        log.warning("万圣节当前为英雄难度，返回重新选择普通难度合作")
        if action_utils.find_text_touch(source, "返回"):
            cv_utils.delay(1.5)
            return True
        return False
    if not game_state.has_halloween_coop_normal(source):
        return False
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_start):
        log.info("点击万圣节任务开始按钮")
        cv_utils.delay(1.5)
        return True
    return False

def click_match_queue(source: Image.Image):
    if action_utils.find_text_touch(source, "队列", y_min=constants.MATCH_QUEUE_Y_MIN):
        log.info("点击队列开始匹配")
        cv_utils.delay(3)
        return True
    return False

# Arclight actions
def click_arclight_start(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_start):
        log.debug("开始孤光任务")
        cv_utils.delay(3)
        return True
    return False

def click_arclight_task_list(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_task_list, accuracy=0.85):
        log.debug("选择孤光任务")
        cv_utils.delay(0.5)
        return True
    return False

def click_arclight_map(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_map):
        log.debug("点击孤光地图")
        cv_utils.delay(0.3)
        return True
    return False

def click_arclight_intros(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_intros):
        log.debug("点击孤光标记")
        cv_utils.delay(0.3)
        return True
    return False

def click_main_task_award(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_main_take_task_award, accuracy=0.8):
        log.debug("主界面点击任务奖励")
        cv_utils.delay(0.5)
        return True
    return False

def click_arclight_take_award(source: Image.Image):
    if action_utils.find_pic_either_touch(source, *game_state.img_arclight_take_award, accuracy=0.85):
        log.debug("领取孤光任务奖励")
        cv_utils.delay(0.5)
        return True
    return False

def click_arclight_back(source: Image.Image):
    if action_utils.find_pic_touch(source, game_state.img_arclight_back):
        log.debug("孤光任务地图已做完返回")
        cv_utils.delay(0.5)
        return True
    return False

# -----------------------------------------------------------------------------
# 复杂逻辑与数据处理
# -----------------------------------------------------------------------------

def get_zh(s):
    return "".join(re.findall(r"[\u4e00-\u9fa5]+", s))

def recognize_exp_reward(source: Image.Image):
    area = constants.EXP_NUMBER_AREA
    img = source.crop((ctx.adaptor.base_width / 2 + area[0], area[1], ctx.adaptor.base_width / 2 + area[2], area[3]))
    exp = cv_utils.recognize_number(img)
    if exp >= 0:
        exp_str = str(exp)
        if exp_str.startswith("4"):
            exp = int(exp_str[1:]) if len(exp_str) > 1 else 0
    if exp < 0:
        exp = 0
    return exp

def recognize_exp_unit_name(source: Image.Image):
    area = constants.EXP_UNIT_NAME_AREA
    img = source.crop((ctx.adaptor.base_width / 2 + area[0], area[1], ctx.adaptor.base_width / 2 + area[2], area[3]))
    return get_zh(cv_utils.get_texts(img, merge=True))

def recognize_settlement_exp(source: Image.Image):
    area = constants.SETTLEMENT_EXP_AREA
    img = source.crop((ctx.adaptor.base_width / 2 + area[0], area[1], ctx.adaptor.base_width / 2 + area[2], area[3]))
    exp = cv_utils.recognize_number(img)
    if exp >= 0:
        exp_str = str(exp)
        if (exp_str.startswith("4") and exp > 400) or (exp_str.startswith("7") and exp > 700):
            exp = int(exp_str[1:]) if len(exp_str) > 1 else 0
    if exp < 0 or exp > 1000:
        exp = 0
    return exp


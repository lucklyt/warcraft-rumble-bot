# cython: language_level=3
import os

from PIL import Image

from action import action_utils
from conf import conf, constants
from utils import cv_utils

# 预加载图片资源
image_loading = Image.open(os.path.join(conf.static_path, "img/loading.png"))
image_pvp_vs = Image.open(os.path.join(conf.static_path, "img/pvp_vs.png"))
battle_continue_img = Image.open(os.path.join(conf.static_path, "img/battle_continue.png"))
image_pvp_emoji = Image.open(os.path.join(conf.static_path, "img/pvp_emotion.png"))
image_pve_pause = Image.open(os.path.join(conf.static_path, "img/battle_pause.png"))
image_take_lost_button = Image.open(os.path.join(conf.static_path, "img/take_lost_button.png"))
img_exp_choose = Image.open(os.path.join(conf.static_path, "level/choose_exp.png"))
img_level_up = Image.open(os.path.join(conf.static_path, "level/level_up.png"))
img_support = Image.open(os.path.join(conf.static_path, "img/support.png"))

img_arclight_start = [Image.open(os.path.join(conf.static_path, "arclight/task_start_tag.png"))]
img_arclight_task_list = [Image.open(os.path.join(conf.static_path, "arclight/task_list_tag.png")),
                          Image.open(os.path.join(conf.static_path, "arclight/task_list_tag2.png"))]
img_arclight_map = [Image.open(os.path.join(conf.static_path, "arclight/map_tag.png")),
                    Image.open(os.path.join(conf.static_path, "arclight/map_tag2.png"))]
img_arclight_intros = [Image.open(os.path.join(conf.static_path, "arclight/intro.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro2.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro3.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro5.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro6.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro7.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro8.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro9.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro10.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro11.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro12.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro13.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro14.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro15.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro16.png")),
                       Image.open(os.path.join(conf.static_path, "arclight/intro4.png"))]
img_main_take_task_award = [Image.open(os.path.join(conf.static_path, "task/main_take_task_award.png")),
                            Image.open(os.path.join(conf.static_path, "task/take_exp_award.png"))]
img_arclight_take_award = [Image.open(os.path.join(conf.static_path, "arclight/take_award.png")),
                           Image.open(os.path.join(conf.static_path, "arclight/take_award2.png"))]
img_arclight_back = Image.open(os.path.join(conf.static_path, "arclight/back.png"))
img_halloween_tag = [Image.open(os.path.join(conf.static_path, "halloween/halloween_tag.png")),
                     Image.open(os.path.join(conf.static_path, "halloween/halloween_tag_orig.png"))]
img_halloween_entry = [Image.open(os.path.join(conf.static_path, "halloween/halloween_entry_native.png")),
                       Image.open(os.path.join(conf.static_path, "halloween/halloween_entry.png")),
                       Image.open(os.path.join(conf.static_path, "halloween/halloween_entry_orig.png"))]




def is_main_title(source: Image.Image):
    y_min, y_max = constants.MAIN_TITLE_Y_RANGE
    return cv_utils.find_text_either(source, "竞技", y_min=y_min, y_max=y_max)


def is_loading(source: Image.Image):
    if cv_utils.find_pic_max_pos(source, image_loading):
        return True
    if cv_utils.find_text_either(source, "点击跳"):
        return True
    return cv_utils.find_text_either(source, "加载中")


def is_cut_scenes(source: Image.Image):
    if cv_utils.find_text_either(source, "点击跳过"):
        return True
    return cv_utils.find_pic_max_pos(source, image_pvp_vs)


def is_battle_pause(source: Image.Image):
    return cv_utils.find_text_either(source, "重来", "设置", "投降")


def is_battle_paused_by_system(source: Image.Image):
    return cv_utils.find_pic_max_pos(source, battle_continue_img)


def is_in_battle(source: Image.Image):
    return cv_utils.find_pics(source, image_pvp_emoji, image_pve_pause)


def is_settlement_interface(source: Image.Image):
    return cv_utils.find_text_either(source, "继续", "世界地图")


def has_lost_thing(source: Image.Image):
    return cv_utils.find_text_either(source, "未领取的物品")


def has_unit_award(source: Image.Image):
    return cv_utils.find_text_either(source, "士兵选择", "主将选择")


def has_rank_up(source: Image.Image):
    return cv_utils.find_text_either(source, "名提升")


def has_exp_choose(source: Image.Image):
    return cv_utils.find_pic_max_pos(source, img_exp_choose)


def has_level_up(source: Image.Image):
    if cv_utils.find_text_either(source, "等级提升"):
        return True
    if cv_utils.find_pic_max_pos(source, img_level_up):
        return True
    return False


def has_user_level_up(source: Image.Image):
    return cv_utils.find_text_either(source, "收藏等级提升", "经验值奖励提高")


def has_error_confirm(source: Image.Image):
    return cv_utils.find_text_all(source, "错", "确定")


def has_network_error(source: Image.Image):
    return cv_utils.find_text_all(source, "连接错误", "重试")


def has_google_play_error(source: Image.Image):
    return cv_utils.find_text_all(source, "Something went wrong")


def has_session_error(source: Image.Image):
    return cv_utils.find_text_all(source, "会话错误")


def has_server_wait(source: Image.Image):
    return cv_utils.find_text_either(source, "等待服务器")


def has_support_icon(source: Image.Image):
    return cv_utils.find_pic_max_pos(source, img_support)


def has_exit_game_dialog(source: Image.Image):
    return cv_utils.find_text_all(source, "退出游戏", "取消")


def has_h5_close_button(source: Image.Image):
    area = constants.H5_CLOSE_CHECK_AREA
    img = cv_utils.crop_image(source, (area[0], area[1]), (area[2], area[3]))
    return cv_utils.find_text_either(img, "Done")


def has_task_start(source: Image.Image):
    return cv_utils.find_text_all(source, "任务", "开始")


def has_task_claim(source: Image.Image):
    y_min, y_max = constants.TASK_CLAIM_Y_RANGE
    return cv_utils.find_text_either(source, "领取", y_min=y_min, y_max=y_max)


def has_pvp_interface(source: Image.Image):
    y_min, y_max = constants.PVP_BUTTON_Y_RANGE
    return cv_utils.find_text_either(source, "竞技", y_min=y_min, y_max=y_max)


def has_pvp_match(source: Image.Image):
    return cv_utils.find_text_either(source, "乱斗")


def has_winter_task_tab(source: Image.Image):
    return cv_utils.find_text_all(source, "任务", "挑战")


def has_winter_task_normal(source: Image.Image):
    return cv_utils.find_text_either(source, "普通难度合作")

def has_arthas_task_normal(source: Image.Image):
    return cv_utils.find_text_either(source, "普通")


def has_winter_task_start(source: Image.Image):
    return cv_utils.find_text_either(source, "火箭树")

def has_arthas_task_start(source: Image.Image):
    return cv_utils.find_text_either(source, "尖塔下层")


def has_match_queue(source: Image.Image):
    return cv_utils.find_text_either(source, "加入队列", "队列", y_min=constants.MATCH_QUEUE_Y_MIN)


def has_halloween_tag(source: Image.Image):
    return cv_utils.find_pics(source, *img_halloween_tag, accuracy=0.82) is not None


def has_halloween_entry(source: Image.Image):
    return cv_utils.find_pics(source, *img_halloween_entry, accuracy=0.75) is not None


def has_halloween_dialog(source: Image.Image):
    return cv_utils.find_text_all(source, "万圣节", "挑战")


def has_halloween_challenges(source: Image.Image):
    return cv_utils.find_text_either(source, "活动挑战", "制作南瓜灯", "使用万圣节棋子")


def has_halloween_coop_normal(source: Image.Image):
    return cv_utils.find_text_either(source, "普通难度合作")


def has_halloween_task_start(source: Image.Image):
    # 列表中也有相同关卡名和英雄难度文字，不能当成任务详情。
    return (cv_utils.find_text_either(source, "万圣节坚守", "夜色镇")
            and cv_utils.find_text_either(source, "开始")
            and not has_halloween_dialog(source))


# Arclight related checks
def has_arclight_start(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_arclight_start) # Note: this function in action_utils does touch, we might want to separate check and action later


def has_arclight_task_list(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_arclight_task_list, accuracy=0.85)


def has_arclight_map(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_arclight_map)


def has_arclight_intros(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_arclight_intros)


def has_main_task_award(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_main_take_task_award, accuracy=0.8)


def has_arclight_take_award(source: Image.Image):
    return action_utils.find_pic_either_touch(source, *img_arclight_take_award, accuracy=0.85)


def has_arclight_back(source: Image.Image):
    if cv_utils.find_text_either(source, "竞技", "乱斗"):
        return False
    return action_utils.find_pic_touch(source, img_arclight_back)

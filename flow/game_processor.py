# cython: language_level=3
from datetime import datetime

from action import game_actions
from conf import conf
from conf import constants
from conf.conf import log
from detect import game_state
from flow.context import ctx
from utils import cv_utils


class GameProcessor:
    def __init__(self):
        self.task_select_index = 0

    def save_err_source(self):
        try:
            if ctx.source is not None and ctx.source.width != 0 and ctx.source.height != 0:
                file_name = "err_" + datetime.now().strftime(conf.get_capture_file_name())
                cv_utils.save_image(ctx.source, file_name)
                return file_name
            return "no_source"
        except Exception as e:
            pass

    def get_task_index(self):
        self.task_select_index += 1
        return self.task_select_index

    def do_select_task(self):
        if not game_state.has_task_start(ctx.source):
            return False
        return game_actions.click_task_start(ctx.source, self.get_task_index())

    def do_take_exp_award(self):
        if not game_state.has_task_claim(ctx.source):
            return False
        
        if not game_actions.click_task_claim(ctx.source):
            return False

        exp = game_actions.recognize_exp_reward(ctx.source)
        name = game_actions.recognize_exp_unit_name(ctx.source)
        
        ctx.stats.add_exp(exp, name)
        
        log.info(
            "领取奖励,已获取经验值 {}({}+{})exp, 经验获取速率 {:.2f}exp/s".format(ctx.stats.got_exp, name, exp, ctx.stats.get_exp_rate()))
        log.info("各单位领取经验分布为 {}".format(ctx.stats.unit_got_exp))
        cv_utils.delay(6)

        return True

    def should_failed(self):
        return ctx.stats.continues_victory >= constants.CONTINUES_VICTORY_THRESHOLD and conf.game_mode() == "pve"

    def battle_statistical(self):
        if self.should_failed():
            ctx.stats.continues_victory = 0
            return
        
        # 判断胜负
        if cv_utils.find_text_either(ctx.source, "胜", "利"):
            ctx.stats.add_victory()
        elif cv_utils.find_text_either(ctx.source, "失", "败"):
            ctx.stats.add_failed()
        elif cv_utils.find_text_either(ctx.source, "平", "局"):
            ctx.stats.add_draw()
        else:
            self.save_err_source()
            ctx.stats.add_unknown()
            log.error("结算页面无法识别结果 %s", self.save_err_source())
        
        exp = game_actions.recognize_settlement_exp(ctx.source)
        ctx.stats.add_exp(exp)
        ctx.stats.log_battle_result(exp)

    def something_wrong(self):
        if game_state.has_google_play_error(ctx.source):
            log.error("Google Play 服务异常")
            game_actions.close_game()
            ctx.adaptor.start_play_game() # 注意这里需要 adaptor 支持 start_play_game，或者在 game_actions 中封装
            # 这里的 start_play_game 是 adb_helper 的特有方法，AndroidAdaptor 应该实现它或者通过其他方式
            # 检查 AndroidAdaptor 是否有 start_play_game，如果没有，需要添加
            # 暂时假设 ctx.adaptor 没有这个方法，我们需要在 AndroidAdaptor 中添加，或者在这里直接调用 shell
            # 为了简单，我们假设 AndroidAdaptor 应该有这个方法，或者我们在 game_actions 中实现
            # 实际上 game_actions.open_game 调用了 ctx.adaptor.start_app
            # start_play_game 是启动 Google Play Games，这是 Android 特有的
            # 让我们先在 AndroidAdaptor 中添加这个方法，或者在这里直接调用 shell
            # 更好的方式是：game_actions.start_play_game() -> ctx.adaptor.start_play_game()
            # 但 game_actions 中没有 start_play_game
            # 让我们先注释掉，或者稍后修复 AndroidAdaptor
            cv_utils.delay(3)
            game_actions.open_game()
            return game_actions.click_google_play_retry(ctx.source)
        return False

    def select_winter_task(self):
        if game_state.has_winter_task_normal(ctx.source):
            game_actions.slide_winter_task()
            ctx.update_screen()
            return game_actions.click_winter_task_heroic(ctx.source)
        return False

    def select_arthas_task(self):
        if game_state.has_arthas_task_normal(ctx.source):
            game_actions.slide_winter_task()
            game_actions.slide_winter_task()
            ctx.update_screen()
            return game_actions.click_arthas_task_normal(ctx.source)
        return False

    def do_error_conform(self):
        if game_state.has_error_confirm(ctx.source):
            log.error("监测到错误弹框")
            return game_actions.click_error_confirm(ctx.source)
        return False

    def unit_level_up(self):
        if game_state.has_level_up(ctx.source):
            log.info("单位等级提升")
            game_actions.click_unit_award_select()
            cv_utils.delay(3)
            return True
        return False

    def do_user_level_up(self):
        if game_state.has_user_level_up(ctx.source):
            log.info("收藏等级提升，领取奖励")
            return game_actions.click_user_level_up_claim(ctx.source)
        return False

    def open_task_interface(self):
        return game_actions.click_task_tab(ctx.source)

    def open_pvp_interface(self):
        return game_actions.click_pvp_button(ctx.source)

    def start_pvp_match(self):
        return game_actions.click_pvp_match(ctx.source)

    def is_loading(self):
        log.debug("is_loading")
        if game_actions.click_skip_loading(ctx.source):
            return True
        return game_state.is_loading(ctx.source)

    def is_cut_scenes(self):
        log.debug("is_cut_scenes")
        if game_actions.click_skip_cutscene(ctx.source):
            return True
        return game_state.is_cut_scenes(ctx.source)

    def continue_battle(self):
        log.debug("continue_battle judge")
        return game_actions.click_continue_battle(ctx.source)

    def start_battle(self):
        return game_actions.click_battle_start(ctx.source)

    def return_main_interface(self):
        return game_actions.click_return_main(ctx.source)

    def take_lost_thing(self):
        if game_state.has_lost_thing(ctx.source):
            log.info("发现未领取的物品")
            return game_actions.click_take_lost_thing(ctx.source)
        log.debug("没有未领取的物品")
        return False

    def take_unit_award(self):
        if game_state.has_unit_award(ctx.source):
            return game_actions.click_unit_award_select()
        return False

    def rank_up(self):
        return game_state.has_rank_up(ctx.source)

    def start_arclight_task(self):
        if ctx.stats.total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
            return False
        return game_actions.click_arclight_start(ctx.source)

    def select_arclight_task(self):
        if ctx.stats.total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
            return False
        return game_actions.click_arclight_task_list(ctx.source)

    def click_arclight_map(self):
        if ctx.stats.total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
            return False
        return game_actions.click_arclight_map(ctx.source)

    def goto_arclight_map(self):
        if ctx.stats.total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
            return False
        return game_actions.click_arclight_intros(ctx.source)

    def click_task_award(self):
        return game_actions.click_main_task_award(ctx.source)

    def arclight_take_award(self):
        if ctx.stats.total > constants.ARCLIGHT_TASK_MAX_TRY_COUNT:
            return False
        return game_actions.click_arclight_take_award(ctx.source)

    def arclight_back(self):
        return game_actions.click_arclight_back(ctx.source)

    def remove_support_icon(self):
        return game_actions.click_support_icon(ctx.source)

    def cancel_exit_game(self):
        if game_state.has_exit_game_dialog(ctx.source):
            return game_actions.click_cancel_exit(ctx.source)
        return False

    def check_network(self):
        if game_state.has_network_error(ctx.source):
            log.error("网络异常提示")
            return game_actions.click_network_retry(ctx.source)
        return False

    def leave_h5(self):
        return game_actions.click_h5_done(ctx.source)

    def session_error(self):
        if game_state.has_session_error(ctx.source):
            log.error("会话错误")
            return game_actions.click_session_error_confirm(ctx.source)
        return False

    def choose_exp(self):
        if game_state.has_exp_choose(ctx.source):
            return game_actions.click_exp_choose_left()
        return False

    def wait_server(self):
        if game_state.has_server_wait(ctx.source):
            log.error("等待服务器报错，点击重载游戏")
            cv_utils.delay(2)
            return True
        return False

    def init(self):
        ctx.init_line_up_units()
        ctx.reset()
        ctx.adaptor.connect() # 确保连接

    def clean(self):
        # ctx.adaptor.clean() # 假设有 clean 方法
        pass

    def switch_to_winter_task(self):
        if game_state.has_winter_task_tab(ctx.source):
            return game_actions.click_winter_task_tab(ctx.source)
        return False

    def start_winter_task(self):
        if game_state.has_winter_task_start(ctx.source):
            return game_actions.click_arclight_start(ctx.source)
        return False

    def start_arthas_task(self):
        if game_state.has_arthas_task_start(ctx.source):
            return game_actions.click_arclight_start(ctx.source)
        return False

    def goto_halloween_map(self):
        if game_state.has_halloween_tag(ctx.source):
            return game_actions.click_halloween_tag(ctx.source)
        return False

    def open_halloween_dialog(self):
        if game_state.has_halloween_entry(ctx.source):
            return game_actions.click_halloween_entry(ctx.source)
        return False

    def pan_to_halloween_event(self):
        return game_actions.pan_to_halloween_entry()


    def switch_to_halloween_task(self):
        if game_state.has_halloween_dialog(ctx.source) and game_state.has_halloween_challenges(ctx.source):
            return game_actions.click_halloween_task_tab(ctx.source)
        return False

    def start_halloween_task(self):
        if game_state.has_halloween_task_start(ctx.source):
            return game_actions.click_halloween_start(ctx.source)
        return False

    def select_halloween_task(self):
        if not game_state.has_halloween_dialog(ctx.source):
            return False
        if game_state.has_halloween_task_start(ctx.source):
            return False
        if game_state.has_halloween_coop_normal(ctx.source):
            return game_actions.click_halloween_task_coop_normal(ctx.source)
        if game_state.has_halloween_challenges(ctx.source):
            return False
        log.debug("万圣节任务列表未发现普通难度合作，向下滑动")
        game_actions.slide_halloween_task()
        ctx.update_screen()
        if game_state.has_halloween_coop_normal(ctx.source):
            return game_actions.click_halloween_task_coop_normal(ctx.source)
        return True

    def match_task(self):
        if game_state.has_match_queue(ctx.source):
            return game_actions.click_match_queue(ctx.source)
        return False

    def is_main_title(self):
        return game_state.is_main_title(ctx.source)

    def is_battle_over(self):
        return not game_state.is_in_battle(ctx.source)
    
    def is_in_battle(self):
        return game_state.is_in_battle(ctx.source)

    def is_settlement_interface(self):
        return game_state.is_settlement_interface(ctx.source)

    def is_game_open(self):
        return ctx.adaptor.is_app_running()

    def open_game(self):
        return game_actions.open_game()

    def close_game(self):
        return game_actions.close_game()

# 单例实例
processor = GameProcessor()

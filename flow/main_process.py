# cython: language_level=3
import sys
import time
import traceback

from conf import conf
from conf.conf import log
from flow.context import ctx, RunningStatus
from flow.game_processor import processor
from flow.states.prepare_state import PrepareState


def init():
    """Initialize the bot context and game state."""
    ctx.last_battle_time = time.time()
    ctx.start_time = time.time()
    ctx.mode = ""
    ctx.slept = False
    try:
        processor.init()
        if not processor.is_game_open():
            processor.open_game()
    except Exception as e:
        log.error(traceback.format_exc())


def run():
    """
    Main FSM loop.
    
    The bot cycles through states:
    PrepareState -> BattleState -> SettlementState -> RecoveryState -> PrepareState
    
    Each state's execute() method returns the next state to transition to.
    """
    init()
    ctx.status = RunningStatus.Running
    
    # Start with PrepareState
    current_state = PrepareState()
    
    while True:
        if ctx.status == RunningStatus.Stopped:
            log.debug("已停止退出")
            break
        if not conf.schedule_check():
            log.info("不在定时区间，结束")
            break
        
        # Execute current state and get next state
        log.debug(f"当前状态: {current_state.name}")
        current_state.on_enter(ctx)
        next_state = current_state.execute(ctx)
        current_state.on_exit(ctx)
        
        # Transition to next state or stop if None
        if next_state is None:
            log.info("状态机返回 None，停止运行")
            break
        
        current_state = next_state
    
    processor.clean()


def stop():
    """Stop the bot."""
    ctx.status = RunningStatus.Stopped


if __name__ == "__main__":
    run()


# ==============================================================================
# LEGACY CODE - Kept for reference during transition
# The following functions have been migrated to State classes:
# - prepare() -> PrepareState
# - battle_flow() -> BattleState
# - settlement() -> SettlementState
# - check_other() -> RecoveryState
# - restart_game() -> flow/fsm/common.py
# ==============================================================================

# def prepare():
#     try:
#         ctx.enter_battle = False
#         while True:
#             log.debug("准备阶段判断开始")
#             if ctx.status == RunningStatus.Stopped:
#                 return
#             if time.time() - ctx.last_battle_time > 60:
#                 if processor.something_wrong():
#                     return
#             if time.time() - ctx.last_battle_time > ctx.expired_time:
#                 log.error("异常！长时间没进入战斗界面")
#                 restart_game()
#             if not ctx.update_screen():
#                 break
#             if conf.game_mode() == "winter":
#                 if processor.match_task():
#                     continue
#                 if processor.start_winter_task():
#                     continue
#                 if processor.select_winter_task():
#                     continue
#                 if processor.switch_to_winter_task():
#                     continue
#             if processor.is_main_title():
#                 log.debug("在主界面")
#                 if processor.check_network():
#                     continue
#                 if processor.remove_support_icon():
#                     continue
#                 if conf.game_mode() != "pvp":
#                     if processor.click_arclight_map():
#                         continue
#                     if processor.goto_arclight_map():
#                         continue
#                     if processor.click_task_award():
#                         continue
#                     if processor.open_task_interface():
#                         continue
#                 if conf.game_mode() != "pve":
#                     if processor.open_pvp_interface():
#                         continue
#             elif processor.arclight_take_award():
#                 continue
#             elif processor.start_arclight_task():
#                 ctx.enter_battle = True
#                 ctx.mode = "arclight"
#                 break
#             elif processor.select_arclight_task():
#                 continue
#             elif processor.arclight_back():
#                 continue
#             elif processor.do_select_task():
#                 ctx.enter_battle = True
#                 ctx.mode = "pve"
#                 break
#             elif processor.do_take_exp_award():
#                 continue
#             elif conf.game_mode() != "pve" and processor.start_pvp_match():
#                 ctx.enter_battle = True
#                 ctx.mode = "pvp"
#                 break
#             else:
#                 break
#         log.debug("准备阶段结束")
#
#     except KeyboardInterrupt:
#         sys.exit()
#     except Exception as e:
#         processor.save_err_source()
#         log.error(traceback.format_exc())
#
#
# def battle_flow():
#     started = False
#     start_count = 0
#     try:
#         log.debug("战斗阶段判断")
#         st = time.time()
#         battle_processor.map_init(ctx.mode)
#         battle_processor.reset_placement_order(ctx.mode)
#         while True:
#             if ctx.status == RunningStatus.Stopped:
#                 return
#             if time.time() - st > 360:
#                 log.error("异常!战斗中停留时间过长,重启游戏")
#                 restart_game()
#                 return
#             if start_count > 10:
#                 log.error("点击开始10次仍无反应，估计卡死了重启游戏")
#                 restart_game()
#                 return
#             if not ctx.update_screen():
#                 log.error("获取图片失败")
#                 break
#             if not started or time.time() - ctx.last_battle_time > 3:
#                 if processor.session_error():
#                     break
#                 if processor.continue_battle():
#                     cv_utils.delay(0.2)
#                     continue
#                 if processor.is_battle_over():
#                     if ctx.enter_battle and time.time() - st < 30:
#                         log.debug("战斗中不识别画面，等待时间不够，继续等待")
#                     else:
#                         log.debug("战斗结束退出")
#                         break
#             if not started:
#                 if processor.is_loading():
#                     log.debug("加载中")
#                     cv_utils.delay(0.1)
#                     continue
#                 if processor.is_cut_scenes():
#                     log.debug("战斗动画播放中")
#                     cv_utils.delay(0.1)
#                     continue
#             if not started or time.time() - ctx.last_battle_time > 5:
#                 log.debug("not started and > 5s  since last battle")
#                 if processor.start_battle():
#                     ctx.update_screen()
#                     start_count = start_count + 1
#             if battle_processor.placement_unit() >= 0:
#                 log.debug("placement return >= 0")
#                 started = True
#                 ctx.last_battle_time = time.time()
#
#         log.debug("战斗阶段结束")
#     except KeyboardInterrupt:
#         sys.exit()
#     except Exception as e:
#         log.error(traceback.format_exc())
#         processor.save_err_source()
#
#
# def settlement():
#     try:
#         got = False
#         log.debug("结算阶段判断")
#         while True:
#             if ctx.status == RunningStatus.Stopped:
#                 return
#             if not ctx.update_screen():
#                 break
#             if time.time() - ctx.last_battle_time > ctx.expired_time:
#                 log.error("异常！长时间没进入战斗界面")
#                 restart_game()
#                 return
#             if processor.is_settlement_interface():
#                 log.debug("在结算页面")
#                 if not got:
#                     processor.battle_statistical()
#                     got = True
#                 if processor.return_main_interface():
#                     if not ctx.update_screen():
#                         break
#                     if processor.do_take_exp_award():
#                         break
#             else:
#                 break
#     except KeyboardInterrupt:
#         sys.exit()
#     except Exception as e:
#         log.error(traceback.format_exc())
#
#
# def check_other():
#     try:
#         log.debug("检查其他")
#         if ctx.status == RunningStatus.Stopped:
#             return
#         if processor.do_take_exp_award():
#             return
#         if  ctx.stats.total != 0 and ctx.stats.total % 1000 == 0:
#             log.info("休息半小时")
#             processor.close_game()
#             st = time.time()
#             while True:
#                 if ctx.status == RunningStatus.Stopped:
#                     return
#                 if time.time() - st > 1800:
#                     restart_game()
#                     return
#                 time.sleep(1)
#         if time.time() - ctx.last_battle_time < 30:
#             return
#         if time.time() - ctx.last_battle_time > ctx.expired_time:
#             log.error("异常！长时间没进入战斗界面")
#             restart_game()
#             return
#         if not ctx.update_screen():
#             return
#         if processor.check_network():
#             return
#         if processor.take_unit_award():
#             return
#         elif processor.do_error_conform():
#             return
#         elif processor.do_user_level_up():
#             return
#         elif processor.unit_level_up():
#             return
#         elif not processor.is_game_open():
#             processor.open_game()
#             return
#         elif processor.take_lost_thing():
#             log.info("未领取的物品!")
#         elif processor.choose_exp():
#             return
#         elif processor.wait_server():
#             return
#         elif processor.rank_up():
#             log.info("排名提升")
#         elif processor.leave_h5():
#             return
#         elif processor.cancel_exit_game():
#             return
#         return
#     except KeyboardInterrupt:
#         sys.exit()
#     except Exception as e:
#         processor.save_err_source()
#         log.error(traceback.format_exc())
#
#
# def restart_game():
#     processor.close_game()
#     processor.open_game()
#     ctx.last_battle_time = time.time()


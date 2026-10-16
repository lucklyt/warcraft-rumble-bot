# cython: language_level=3
"""
PrepareState: Handles pre-battle preparation and navigation.
"""
import sys
import time
import traceback
from typing import Optional

from conf import conf
from conf.conf import log
from flow.context import RunningStatus
from flow.fsm.common import restart_game
from flow.fsm.state import State
from flow.game_processor import processor


class PrepareState(State):
    """
    Prepare state handles:
    - Navigation to task/battle selection
    - Checking for network errors
    - Starting tasks (PVE/PVP/Arclight/Winter)
    
    Transitions to:
    - BattleState when a battle is started
    - RecoveryState when something goes wrong or no action taken
    - None when stopped
    """
    
    def execute(self, ctx) -> Optional[State]:
        from flow.states.battle_state import BattleState
        from flow.states.recovery_state import RecoveryState
        
        try:
            ctx.enter_battle = False
            while True:
                log.debug("准备阶段判断开始")
                if ctx.status == RunningStatus.Stopped:
                    return None
                if time.time() - ctx.last_battle_time > 60:
                    if processor.something_wrong():
                        return RecoveryState()
                if time.time() - ctx.last_battle_time > ctx.expired_time:
                    log.error("异常！长时间没进入战斗界面")
                    restart_game()
                if not ctx.update_screen():
                    break
                if conf.game_mode() == "halloween":
                    if processor.match_task():
                        ctx.enter_battle = True
                        ctx.mode = "halloween"
                        break
                    if processor.start_halloween_task():
                        continue
                    if processor.select_halloween_task():
                        continue
                    if processor.switch_to_halloween_task():
                        continue
                    if processor.open_halloween_dialog():
                        continue
                    if processor.goto_halloween_map():
                        continue
                if conf.game_mode() == "winter":
                    if processor.match_task():
                        continue
                    if processor.start_winter_task():
                        continue
                    if processor.select_winter_task():
                        continue
                    if processor.switch_to_winter_task():
                        continue
                if conf.game_mode() == "arthas":
                    if processor.match_task():
                        continue
                    if processor.start_arthas_task():
                        continue
                    if processor.select_arthas_task():
                        continue
                    if processor.switch_to_winter_task():
                        continue
                if processor.is_main_title():
                    log.debug("在主界面")
                    if processor.check_network():
                        continue
                    if processor.remove_support_icon():
                        continue
                    if conf.game_mode() == "halloween":
                        if processor.open_halloween_dialog():
                            continue
                        if processor.goto_halloween_map():
                            continue
                        if processor.pan_to_halloween_event():
                            continue
                        break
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
                elif processor.start_pvp_match():
                    ctx.enter_battle = True
                    ctx.mode = "pvp"
                    break
                elif processor.arclight_take_award():
                    continue
                elif processor.start_arclight_task():
                    ctx.enter_battle = True
                    ctx.mode = "arclight"
                    break
                elif processor.select_arclight_task():
                    continue
                elif processor.arclight_back():
                    continue
                elif processor.do_select_task():
                    ctx.enter_battle = True
                    ctx.mode = "pve"
                    break
                elif processor.do_take_exp_award():
                    continue
                else:
                    break
            log.debug("准备阶段结束")
            
            # Transition to BattleState if we entered battle, otherwise Recovery
            if ctx.enter_battle:
                return BattleState()
            else:
                return RecoveryState()

        except KeyboardInterrupt:
            sys.exit()
        except Exception as e:
            processor.save_err_source()
            log.error(traceback.format_exc())
            return RecoveryState()

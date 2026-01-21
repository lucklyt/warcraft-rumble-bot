# cython: language_level=3
"""
RecoveryState: Handles miscellaneous checks, errors, and recovery actions.
"""
from flow.states.settlement_state import SettlementState
import sys
import time
import traceback
from typing import Optional

from conf.conf import log
from flow.context import RunningStatus
from flow.fsm.common import restart_game
from flow.fsm.state import State
from flow.game_processor import processor


class RecoveryState(State):
    """
    Recovery state handles:
    - Checking for and handling various error dialogs
    - Taking rewards and handling level-ups
    - Periodic rest breaks
    - Ensuring game is running
    
    Transitions to:
    - PrepareState to continue the main loop
    - None when stopped
    """
    
    def execute(self, ctx) -> Optional[State]:
        from flow.states.prepare_state import PrepareState
        
        try:
            log.debug("检查其他")
            if ctx.status == RunningStatus.Stopped:
                return None
            if processor.do_take_exp_award():
                return PrepareState()
            if ctx.stats.total != 0 and ctx.stats.total % 1000 == 0:
                log.info("休息半小时")
                processor.close_game()
                st = time.time()
                while True:
                    if ctx.status == RunningStatus.Stopped:
                        return None
                    if time.time() - st > 1800:
                        restart_game()
                        return PrepareState()
                    time.sleep(1)
            if processor.is_in_battle():
                return PrepareState()
            if processor.is_settlement_interface():
                return SettlementState()
            if time.time() - ctx.last_battle_time < 30:
                return PrepareState()
            if time.time() - ctx.last_battle_time > ctx.expired_time:
                log.error("异常！长时间没进入战斗界面")
                restart_game()
                return PrepareState()
            if not ctx.update_screen():
                return PrepareState()
            if processor.check_network():
                return PrepareState()
            if processor.take_unit_award():
                return PrepareState()
            elif processor.do_error_conform():
                return PrepareState()
            elif processor.do_user_level_up():
                return PrepareState()
            elif processor.unit_level_up():
                return PrepareState()
            elif not processor.is_game_open():
                processor.open_game()
                return PrepareState()
            elif processor.take_lost_thing():
                log.info("未领取的物品!")
            elif processor.choose_exp():
                return PrepareState()
            elif processor.wait_server():
                return PrepareState()
            elif processor.rank_up():
                log.info("排名提升")
            elif processor.leave_h5():
                return PrepareState()
            elif processor.cancel_exit_game():
                return PrepareState()
            return PrepareState()
        except KeyboardInterrupt:
            sys.exit()
        except Exception as e:
            processor.save_err_source()
            log.error(traceback.format_exc())
            return PrepareState()

# cython: language_level=3
"""
SettlementState: Handles post-battle settlement and rewards.
"""
import sys
import time
import traceback
from typing import Optional

from conf.conf import log
from flow.context import RunningStatus
from flow.fsm.common import restart_game
from flow.fsm.state import State
from flow.game_processor import processor


class SettlementState(State):
    """
    Settlement state handles:
    - Collecting battle statistics
    - Claiming rewards
    - Returning to main interface
    
    Transitions to:
    - RecoveryState after settlement completes
    - None when stopped
    """
    
    def execute(self, ctx) -> Optional[State]:
        from flow.states.recovery_state import RecoveryState
        
        try:
            got = False
            log.debug("结算阶段判断")
            while True:
                if ctx.status == RunningStatus.Stopped:
                    return None
                if not ctx.update_screen():
                    break
                if time.time() - ctx.last_battle_time > ctx.expired_time:
                    log.error("异常！长时间没进入战斗界面")
                    restart_game()
                    return RecoveryState()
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
            
            return RecoveryState()
            
        except KeyboardInterrupt:
            sys.exit()
        except Exception as e:
            log.error(traceback.format_exc())
            return RecoveryState()

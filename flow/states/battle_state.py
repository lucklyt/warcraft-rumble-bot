# cython: language_level=3
"""
BattleState: Handles in-battle unit placement and combat logic.
"""
import sys
import time
import traceback
from typing import Optional

from conf.conf import log
from flow import battle_processor
from flow.context import RunningStatus
from flow.fsm.common import restart_game
from flow.fsm.state import State
from flow.game_processor import processor
from utils import cv_utils


class BattleState(State):
    """
    Battle state handles:
    - Initializing battle map and placement order
    - Placing units during combat
    - Detecting battle end
    
    Transitions to:
    - SettlementState when battle ends
    - RecoveryState on error/timeout
    - None when stopped
    """
    
    def execute(self, ctx) -> Optional[State]:
        from flow.states.settlement_state import SettlementState
        from flow.states.recovery_state import RecoveryState
        
        started = False
        start_count = 0
        try:
            log.debug("战斗阶段判断")
            st = time.time()
            battle_processor.map_init(ctx.mode)
            battle_processor.reset_placement_order(ctx.mode)
            while True:
                if ctx.status == RunningStatus.Stopped:
                    return None
                if time.time() - st > 360:
                    log.error("异常!战斗中停留时间过长,重启游戏")
                    restart_game()
                    return RecoveryState()
                if start_count > 10:
                    log.error("点击开始10次仍无反应，估计卡死了重启游戏")
                    restart_game()
                    return RecoveryState()
                if not ctx.update_screen():
                    log.error("获取图片失败")
                    break
                if not started or time.time() - ctx.last_battle_time > 3:
                    if processor.session_error():
                        break
                    if processor.continue_battle():
                        cv_utils.delay(0.2)
                        continue
                    if processor.is_battle_over():
                        if ctx.enter_battle and time.time() - st < 30:
                            log.debug("战斗中不识别画面，等待时间不够，继续等待")
                        else:
                            log.debug("战斗结束退出")
                            break
                if not started:
                    if processor.is_loading():
                        log.debug("加载中")
                        cv_utils.delay(0.1)
                        continue
                    if processor.is_cut_scenes():
                        log.debug("战斗动画播放中")
                        cv_utils.delay(0.1)
                        continue
                if not started or time.time() - ctx.last_battle_time > 5:
                    log.debug("not started and > 5s  since last battle")
                    if processor.start_battle():
                        ctx.update_screen()
                        start_count = start_count + 1
                if battle_processor.placement_unit() >= 0:
                    log.debug("placement return >= 0")
                    started = True
                    ctx.last_battle_time = time.time()

            log.debug("战斗阶段结束")
            cv_utils.delay(5)
            return SettlementState()
            
        except KeyboardInterrupt:
            sys.exit()
        except Exception as e:
            log.error(traceback.format_exc())
            processor.save_err_source()
            return RecoveryState()

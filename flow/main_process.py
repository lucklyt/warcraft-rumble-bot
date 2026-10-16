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

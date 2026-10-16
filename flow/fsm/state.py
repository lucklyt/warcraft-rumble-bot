# cython: language_level=3
"""
Base State class for the Finite State Machine.
"""
from abc import ABC, abstractmethod
from typing import Optional, TYPE_CHECKING

if TYPE_CHECKING:
    from flow.context import BotContext


class State(ABC):
    """
    Abstract base class for all states in the FSM.
    
    Each state implements:
    - execute(): Main logic that runs when in this state
    - on_enter(): Optional setup when entering this state
    - on_exit(): Optional cleanup when leaving this state
    """
    
    def __init__(self):
        self.name = self.__class__.__name__
    
    def on_enter(self, ctx: 'BotContext') -> None:
        """
        Called when entering this state.
        Override to add initialization logic.
        """
        pass
    
    def on_exit(self, ctx: 'BotContext') -> None:
        """
        Called when exiting this state.
        Override to add cleanup logic.
        """
        pass
    
    @abstractmethod
    def execute(self, ctx: 'BotContext') -> Optional['State']:
        """
        Main execution logic for this state.
        
        Returns:
            The next state to transition to, or None to stop the FSM.
        """
        pass

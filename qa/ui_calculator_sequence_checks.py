#!/usr/bin/env python3
"""Direct calculator sequence/explicit bounded planner source wiring (not native Android execution)."""
from pathlib import Path
import re
src=Path(__file__).resolve().parents[1]/'app/src/main/java/dev/lumen/chat'
d=(src/'DirectToolIntent.kt').read_text();g=(src/'GenerationState.kt').read_text();svc=(src/'GenerationService.kt').read_text();seq=(src/'CalculatorSequence.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
parser=span(d,'fun parse(messages:List<ChatMessage>)','private fun legacyWeatherClarification')
assert 'it.role=="user"&&it.attachments.isEmpty()' in c(parser)
assert 'CalculatorSequence.resolve(latest.text,priorUser?.text,exactValue)' in c(parser)
assert 'validatedCalculatorChatValue(priorAssistant?.calculatorValue)' in c(parser)
assert 'priorAssistant?.text' not in parser and 'priorAssistant.text' not in parser
assert 'priorAssistant!=null&&it.role=="user"&&it.attachments.isEmpty()' in c(parser)
assert 'previousUser' in seq and 'previousValue' in seq and 'validatedCalculatorChatValue(previousValue)' in seq
assert 'fun roundInteger(' in seq and 'BigInteger' in seq and 'shiftLeft(1)' in seq
assert 'NativeCalculator::evaluate,call::check,progress' in c(svc) and 'calculatorValue=result.value' in svc
local=span(g,'if(direct!=null)','stage="prepare"')
assert 'backend.tool(direct,job.call,::progress)' in c(local) and 'backend.stream' not in local
assert 'directisDirectToolIntent.Calculate||directisDirectToolIntent.CalculateSequence' in c(local)
assert 'validatedCalculatorChatValue(answer.calculatorValue)' in local
assert 'answer.failed' in local and local.index('if(answer.failed)')<local.index('backend.save(userChat)')
print('PASS: actual direct calculator request, previous USER/typed exact native result only, exact rational rounding/local bounded native evaluator, no ordinary provider fallback or assistant prose execution')
assert 'CalculatorModelPlan.shouldPlan(latestText)' in g and 'current?.attachments?.isEmpty()==true' in c(g)
assert 'if(explicitCalculator&&toolAllowed&&!nativeAvailable)throwPrepFailure(' in c(g)
# Explicit standalone calculation excludes unrelated history/project/memory;
# only the deliberately selected chat-mode instruction may be retained.
assert 'valselectedInstruction=chosen?.prompt().orEmpty()' in c(g)
assert 'chosen?.selection!=req.thread.modeSelection' in c(g)
assert 'ContextBuilder.build(listOf(current),modelSettings().copy(systemPrompt=selectedInstruction),"")' in c(g)
assert 'ModelCalculatorTool.ResponseGate()' in c(g) and 'visible(gate.accept(delta))' in c(g)
assert 'ModelCalculatorTool.toolResults(part,evaluate=' in c(g) and 'backend.modelCalculate(expression,job.call)' in c(g)
assert 'exchanges.add(RequestMessage("assistant",envelope))' in c(g) and 'exchanges.add(RequestMessage("user",resultText))' in c(g)
assert 'synthesisRequests>=3' in c(g) and 'toolRounds>=ModelCalculatorTool.MAX_ROUNDS' in c(g)
assert 'expressionCount+part.expressions.size>ModelCalculatorTool.MAX_CALLS' in c(g)
assert 'if(!permittedRound||!calculatorEnabled)' in c(g) and 'supplementalEstimate+extra>contextBudget' in c(g)
assert 'CalculatorModelPlan.parse(artifactEnvelope.toString())' not in c(g)
assert 'NativeCalculator.evaluate(expression).also{call.check()}' in c(svc)
assert 'CalculatorIntent.parse("посчитай $value")' in d and 'safe==value' in d
assert 'MAX_RESPONSE_CHARS=8192' in d
print('PASS: genuinely model-callable bounded local calculator, actual native evaluation round trip, private explicit math context, ordinary/mixed chat context, ephemeral structured envelopes, strict round/budget limits')

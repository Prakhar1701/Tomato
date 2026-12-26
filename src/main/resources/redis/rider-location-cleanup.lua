local expected = {'zset', 'zset', 'hash'}
for i = 1, 3 do
    local kind = redis.call('TYPE', KEYS[i]).ok
    if kind ~= 'none' and kind ~= expected[i] then
        return redis.error_reply('Unexpected rider location key type')
    end
end
local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
local cutoff = now - tonumber(ARGV[1])
local members = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', string.format('%.0f', cutoff),
    'LIMIT', 0, tonumber(ARGV[2]))
if #members > 0 then
    redis.call('ZREM', KEYS[1], unpack(members))
    redis.call('ZREM', KEYS[2], unpack(members))
    redis.call('HDEL', KEYS[3], unpack(members))
end
return #members

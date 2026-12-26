local value = redis.call('HGET', KEYS[1], ARGV[1])
local score = redis.call('ZSCORE', KEYS[2], ARGV[1])
if not value or not score then
    return {}
end
local lat, lng, observed, seen = string.match(value, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
if not seen or tonumber(seen) ~= tonumber(score) then
    return {}
end
local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
if tonumber(seen) <= now - tonumber(ARGV[2]) then
    return {}
end
return {lat, lng, observed, seen}
